-- V16: 过期时间未确认账号的 password_expire_pending 回填 (2026-09-11)
--
-- 背景 (bug): 手动创建路径 HostAccountServiceImpl#create (含 quickCreate 复用) 建号时
-- 只 set username / password / accountType 三个业务字段, 未显式写 password_expire_pending;
-- MyBatis-Plus 默认 insertStrategy=NOT_NULL 会跳过 null 列, 于是落库取 DDL 默认值 0。
-- 而「password_expire_time IS NULL 且 password_expire_pending = 0」在全项目被定义为
-- 「已确认永不过期」(见 V1__init_schema.sql 列注释 / IHostAccountService javadoc /
-- HostAccountServiceImpl#isNeverExpire), 于是这些账号被静默伪装成「永不过期」——
-- 前端不显示待同步标记, 也没有任何可重试的信号。
-- 对照: 批量导入路径 AccountImportServiceImpl#processOneRow (新建 + 覆盖两个分支) 显式置 1;
-- updatePassword / ResetExpiryResultHandler 也都显式置 1, 只有手动创建漏了。
--
-- 配套代码: HostAccountServiceImpl#create 在 save 前补 account.setPasswordExpirePending(true)。
--
-- 回填口径: 「expire_time IS NULL 且 pending = 0」中, 只动**非导入来源**的行 —— 即本 bug 可能写坏的那批。
-- (严格说该子集 = {被 bug 写坏的} ∪ {手动建号后 getExpireTime 成功确认过"永不过期"的};
--  后者被归为「待验证」只是多查一次、查完仍回 NULL+0, 收敛无副作用 —— 因为它们与前者同形, 无法区分。)
--
--   * 为什么排除导入来源: 导入路径建号即显式置 pending = 1, 所以导入账号若出现在 NULL + 0 集合里,
--     只可能是 getExpireTime 成功执行过、并由 clearExpirePending 主动清 0 —— 那是「已确认永不过期」的
--     合法终态, 不需要重查。反之, 非导入来源的 NULL + 0 才是一个无法区分「从未查过 / 查失败 /
--     确认永不过期」的模糊态 —— 这正是本 bug 的产物, 必须回到「待验证」。
--
--   * 排除口径用 account_import_row.account_id 反查: 导入的 SUCCESS / OVERWRITTEN 行会回填该列
--     (SKIPPED / FAILED 行为 NULL)。这是一个**事实**信号而非启发式推断, 可靠。
--     它也顺带覆盖"手工建号后被导入 OVERWRITTEN"的账号 (其密码已被导入重置, 归入导入侧)。
--
--   * **不要用 create_by 判「人工 vs 导入」**: submit() → processStage1(...) 是 self-call,
--     @Async("importExecutor") 代理被绕过 (见 AccountImportServiceIT 注释 "因为 processStage2 调
--     processStage1 时是 self-call, @Async 代理被绕过"), 导入实际同步跑在 HTTP 请求线程里、
--     SecurityContext 仍然有效 → 导入账号的 create_by 同样是真实用户名, 与手动创建同形, 区分不了。
--
--   * 不能反着用 host.created_source: 那列在 host 表且是 host 级, 同主机下的手工号 / 导入号
--     混在一起分不开 (且 quickCreate 新建 host 时传的也是 CreatedSource.IMPORT)。
--
--   * pending = 1 的行无需处理; expire_time 有值的行是「已确认」态, 不会被本语句碰到。
--
-- 注意: 本次回填只修正状态标记, 不会自动触发重查 —— 当前代码库没有任何按
-- password_expire_pending 过滤的查询 (idx_pending 索引暂无消费方)。要让这些账号真正拿到
-- 过期时间, 需另行发起「SSH账号过期时间查询」(单目标 / 批量 / 全部) 或挂一个定时任务。
--
-- 索引: host_account 侧走 idx_pending; account_import_row 没有 account_id 索引 (只有 idx_task_id),
-- 子查询为全表扫 —— 一次性迁移 + DEMO 数据量下可接受, 故不额外加索引。
--
-- 排障用 (迁移前可先跑, 确认影响面):
--   SELECT COUNT(*) FROM host_account ha
--   WHERE ha.password_expire_time IS NULL AND ha.password_expire_pending = 0
--     AND NOT EXISTS (SELECT 1 FROM account_import_row r WHERE r.account_id = ha.id);

-- 刻意**只改状态标记一个字段, 不动 update_time / update_by**:
-- 这只是一次状态语义纠正, 不是业务变更 —— 保留原审计信息 (谁建的 / 何时建的 / 最后谁改的)
-- 才能让后续排查继续追溯到"这行是谁在什么时候留下的", 改了反而破坏证据链。
-- 该取舍与 V14__process_identity_invariant.sql 的存量回填先例一致 (同样不动审计字段)。
-- 末尾的 NOT EXISTS 用于排除导入来源: 导入建号即 pending=1, 故其落在 NULL+0 时只可能是
-- 「已确认永不过期」的合法终态。
UPDATE host_account ha
SET ha.password_expire_pending = 1
WHERE ha.password_expire_time IS NULL
  AND ha.password_expire_pending = 0
  AND NOT EXISTS (
      SELECT 1 FROM account_import_row r WHERE r.account_id = ha.id
  );

-- 迁移后自检 (期望 0 行):
--   SELECT COUNT(*) FROM host_account ha
--   WHERE ha.password_expire_time IS NULL AND ha.password_expire_pending = 0
--     AND NOT EXISTS (SELECT 1 FROM account_import_row r WHERE r.account_id = ha.id);
