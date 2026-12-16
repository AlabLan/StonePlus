package io.github.alablan.stoneplus.support;

import io.github.alablan.stoneplus.auth.PasswordEncoder;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.AccountImportRowMapper;
import io.github.alablan.stoneplus.host.mapper.AccountImportTaskMapper;
import io.github.alablan.stoneplus.host.mapper.AccountLabelMapper;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostLabelMapper;
import io.github.alablan.stoneplus.host.mapper.HostLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.HostDefaults;
import io.github.alablan.stoneplus.host.service.IAccountImportService;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostLabelService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshTaskPipeline;
import io.github.alablan.stoneplus.task.mapper.TaskMapper;
import io.github.alablan.stoneplus.task.service.TaskService;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import io.github.alablan.stoneplus.user.service.IUserService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInfo;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;

/**
 * 集成测试基类 (Spring + MyBatis + MockMvc).
 * <p>
 * 行为契约:
 * <ul>
 *   <li>加载 {@code application-test.yml}, 切 DB 到 {@code stone_plus_test}</li>
 *   <li>Flyway 自动跑 V1+V2 建表, 跨测试类复用同一 Spring Context</li>
 *   <li><b>不用 {@code @Transactional}</b>: 会破坏 {@code @TransactionalEventListener(AFTER_COMMIT)} 事件链路</li>
 *   <li><b>双层清理</b>: 每个测试类<strong>启动时</strong>清一次库 ({@link #cleanDbOnClassStart}) +
 *       每个方法 {@code @AfterEach} 清一次 ({@link #cleanupTables}) — 前者挡"上一轮运行中断残留
 *       / 跨类之间落库", 后者保证同类内方法间隔离。新表加进 {@code cleanupTables()} 即可</li>
 *   <li>MockMvc 用 {@code @AutoConfigureMockMvc}, 不起 Tomcat</li>
 * </ul>
 *
 * <h2>测试类继承</h2>
 * <pre>{@code
 *   class HostServiceIT extends IntegrationTestBase {
 *       @Test void test() {
 *           Host h = createHost("192.168.1.1");
 *           HostAccount a = createAccount("192.168.1.1", "testuser", AccountType.ROOT);
 *           // ...
 *       }
 *   }
 * }</pre>
 *
 * <h2>注意</h2>
 * - 所有表无 FK 约束, TRUNCATE 顺序无关 (清单见 {@link #cleanupTables()}, 新增表同步补)
 * - AccountCreatedEvent 监听器在 commit 后才触发, 必须在 @AfterEach 之前等异步完成
 *   (E2E 测试用 Awaitility 等待 host.status 变化)
 *
 * @author Yanglf
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

    // ============== Mappers ==============

    @Autowired protected HostMapper hostMapper;
    @Autowired protected HostAccountMapper accountMapper;
    @Autowired protected HostLabelMapper labelMapper;
    @Autowired protected HostLabelRelationMapper labelRelationMapper;
    @Autowired protected AccountLabelMapper accountLabelMapper;
    @Autowired protected AccountLabelRelationMapper accountLabelRelationMapper;
    @Autowired protected HostAccountCheckLogMapper checkLogMapper;
    @Autowired protected AccountImportTaskMapper importTaskMapper;
    @Autowired protected AccountImportRowMapper importRowMapper;
    @Autowired protected TaskMapper taskMapper;
    @Autowired protected UserMapper userMapper;

    // ============== Services ==============

    @Autowired protected IHostService hostService;
    @Autowired protected IHostAccountService accountService;
    @Autowired protected IHostLabelService labelService;
    @Autowired protected IProcessManagedService processManagedService;
    @Autowired protected IAccountImportService importService;
    @Autowired protected IAccountOperationService operationService;
    @Autowired protected HostCredentialService credentialService;
    @Autowired protected TaskService taskService;
    @Autowired protected IUserService userService;
    @Autowired protected PasswordEncoder passwordEncoder;
    @Autowired protected io.github.alablan.stoneplus.permission.service.IPermissionSeedService permissionSeedService;
    @Autowired protected io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder casbinEnforcerHolder;
    @Autowired protected SshTaskPipeline sshdPipeline;
    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("sshExecutor")
    protected org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor sshExecutor;

    // ============== Utilities / MockMvc ==============

    @Autowired protected SshdTestProperties sshdProps;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected MockMvc mockMvc;
    @Autowired protected Scheduler quartzScheduler;
    @Autowired protected StonePlusProperties stonePlusProperties;

    // ============== Cleanup ==============

    /** 上次执行过"类启动清理"的测试类 — 只在跨类时真清, 避免每个测试方法都清一遍 */
    private static volatile Class<?> lastCleanedClass;

    /**
     * 类启动清理: 保证每个测试类从<strong>干净库</strong>开始。
     * <p>
     * 为什么需要 (2026-09-21 定标): {@link #cleanupTables()} 只在 {@code @AfterEach} 跑 ⇒ 只能
     * 保证"本轮结束时干净"。一旦上一轮运行被中断 (高负载下 SIGTERM 有先例), 末尾清理不执行,
     * 残留行就会毒死下一轮<strong>第一个碰库的类</strong> —— 实证: {@code ScheduledTaskE2EIT}
     * 因残留 1 行 host_account, 调度触发时"解析到 1 个目标" → TCP 预检不可达 → 落 FAILED
     * (期望 SKIPPED)。残留的 scheduled_task 行还会被 {@code ScheduleBootstrapRunner} 在上下文
     * 启动时照单注册成 Quartz job, 污染面更大。
     * <p>
     * 为什么按<strong>类</strong>而不是按方法: 实测清 25 张表 ≈0.3s, 基类下有 55 个类 / 422 个
     * 测试方法 ⇒ 按方法清要多 ~127s (+20%), 按类清只多 ~16s (+2.6%)。类启动清理已能覆盖
     * "上一轮残留"与"跨类之间落库"两类脏数据, 类内方法级隔离仍由 {@code @AfterEach} 保证。
     * <p>
     * 前提: 不允许测试类在 {@code @BeforeAll} 里造库数据 (全仓已核, 现状均为 canned-commands /
     * Validator 初始化)。父类 {@code @BeforeEach} 先于子类执行, 子类自己造数不受影响。
     */
    @BeforeEach
    void cleanDbOnClassStart(TestInfo testInfo) {
        Class<?> testClass = testInfo.getTestClass().orElse(null);
        if (testClass == null || testClass == lastCleanedClass) {
            return;
        }
        cleanupTables();
        lastCleanedClass = testClass;
    }

    @AfterEach
    void cleanupTables() {
        // TRUNCATE 不带条件, 比 DELETE 快; 无 FK, 顺序无关
        // 用户系统表先 truncate (逻辑外键顺序: login_log/session -> user)
        jdbc.execute("TRUNCATE TABLE user_login_log");
        jdbc.execute("TRUNCATE TABLE user_session");
        jdbc.execute("TRUNCATE TABLE user");
        jdbc.execute("TRUNCATE TABLE account_import_row");
        jdbc.execute("TRUNCATE TABLE account_import_task");
        jdbc.execute("TRUNCATE TABLE account_check_item");
        jdbc.execute("TRUNCATE TABLE host_collect_item");
        jdbc.execute("TRUNCATE TABLE task");
        jdbc.execute("TRUNCATE TABLE scheduled_task");
        jdbc.execute("TRUNCATE TABLE host_account_check_log");
        jdbc.execute("TRUNCATE TABLE reset_expiry_log");
        jdbc.execute("TRUNCATE TABLE change_password_log");
        jdbc.execute("TRUNCATE TABLE host_label_relation");
        jdbc.execute("TRUNCATE TABLE host_label");
        jdbc.execute("TRUNCATE TABLE account_label_relation");
        jdbc.execute("TRUNCATE TABLE account_label");
        jdbc.execute("TRUNCATE TABLE host_account");
        jdbc.execute("TRUNCATE TABLE process_managed");
        jdbc.execute("TRUNCATE TABLE process_op_item");
        jdbc.execute("TRUNCATE TABLE process_label_relation");
        jdbc.execute("TRUNCATE TABLE process_label");
        // 服务拓扑 (V32/V35): 先清成员关系再清归属, 然后集群/服务, 最后业务域 (无 FK, 顺序仅是习惯)
        jdbc.execute("TRUNCATE TABLE topo_instance_cluster");
        jdbc.execute("TRUNCATE TABLE topo_instance");
        jdbc.execute("TRUNCATE TABLE topo_service");
        jdbc.execute("TRUNCATE TABLE topo_cluster");
        jdbc.execute("TRUNCATE TABLE topo_domain");
        jdbc.execute("TRUNCATE TABLE systemd_service");
        jdbc.execute("TRUNCATE TABLE systemd_op_item");
        jdbc.execute("TRUNCATE TABLE systemd_label_relation");
        jdbc.execute("TRUNCATE TABLE file_dist_item");
        jdbc.execute("TRUNCATE TABLE file_dist_task");
        // 服务发版 (V36): 先行后任务 (无 FK, 顺序仅是习惯)
        jdbc.execute("TRUNCATE TABLE release_item");
        jdbc.execute("TRUNCATE TABLE release_batch");
        jdbc.execute("TRUNCATE TABLE release_task");
        jdbc.execute("TRUNCATE TABLE release_artifact");
        jdbc.execute("TRUNCATE TABLE host");
        // 权限系统 (V27 V28)
        jdbc.execute("TRUNCATE TABLE sys_policy_change_log");
        jdbc.execute("TRUNCATE TABLE sys_policy_snapshot");
        jdbc.execute("TRUNCATE TABLE sys_policy");
        jdbc.execute("TRUNCATE TABLE sys_role");
        // QRTZ_* 不能 TRUNCATE (运行中 scheduler 持锁), 按 group 删 Quartz job 即可
        // (deleteJob 连带删 trigger); 跨 TestContext 缓存的 context 各自清自己的 group
        try {
            quartzScheduler.deleteJobs(new ArrayList<>(quartzScheduler.getJobKeys(
                    GroupMatcher.jobGroupEquals(stonePlusProperties.getTask().getSchedule().getJobGroup()))));
        } catch (SchedulerException e) {
            throw new IllegalStateException("清理 Quartz job 失败", e);
        }
    }

    // ============== 用户系统测试快捷构造 (RBAC IT) ==============

    @Autowired protected io.github.alablan.stoneplus.permission.service.IPolicyService policyService;

    /**
     * 创建 admin (直接 mapper 写入 ACTIVE + g 绑定 r:ADMIN).
     * <p>
     * v3: 用户-角色唯一真相源是 casbin g 行 (user.role 列已退役),
     * 所以"造一个 X 角色用户" = 插 user 行 + 插 g 绑定 (p/role 定义由 seedAll 提供).
     */
    protected User createAdmin(String username) {
        return createUser(username, "admin-pass-123", java.util.List.of("ADMIN"), UserStatus.ACTIVE);
    }

    /**
     * 通用 user 创建 helper — 角色码集 + 状态; 每个角色码落一条 g 绑定
     * (u:{id}→r:{code}) 并即时 reload enforcer (test profile 无启动种子 runner,
     * 角色定义/p 行仍需调用方或 loginAndGetToken 先行播种).
     */
    protected User createUser(String username, String password, java.util.List<String> roleCodes,
                              UserStatus status) {
        User u = new User();
        u.setId(String.valueOf(IdWorker.getId()));
        u.setUsername(username);
        u.setPasswordHash(passwordEncoder.encode(password));
        u.setEmail(username + "@test.local");
        // phone 唯一约束, 用 139xxxx 随机后缀避免冲突
        u.setPhone(String.format("139%08d", (int) (Math.random() * 100_000_000)));
        u.setStatus(status);
        userMapper.insert(u);
        if (roleCodes != null) {
            for (String code : roleCodes) {
                policyService.insertGIfAbsent(
                        io.github.alablan.stoneplus.permission.entity.SysPolicy.userSubject(u.getId()),
                        io.github.alablan.stoneplus.permission.entity.SysPolicy.roleSubject(code));
            }
        }
        return u;
    }

    /**
     * 调用 UserService.login 拿 token — 给 MockMvc 鉴权请求用.
     * <p>
     * 附带播种权限系统 (幂等 {@code seedAll} + enforcer reload): 收口后 casbin 是唯一权威
     * 判定通道, 开了 {@code stone-plus.auth.rbac-enabled=true} 的 IT 若不带种子数据,
     * 任何 @RequiresPermission 正向断言都会 403. 播种挂在登录助手上是成本最低的统一切入点
     * (RBAC 正向断言路径必然先 login); 要求用户在调用前已落库 (种子映射存量用户 g 行).
     * 关闭 RBAC 的 IT 走同一路径也无害 (种子只写 sys_* 表, 现有 IT 不统计这些表).
     */
    protected String loginAndGetToken(String username, String password) {
        permissionSeedService.seedAll();
        casbinEnforcerHolder.reload();
        var req = new io.github.alablan.stoneplus.user.dto.auth.LoginRequest(username, password);
        var result = userService.login(req, "127.0.0.1", "PC", "TestBrowser", "TestOS");
        return result.session().getToken();
    }

    // ============== 测试数据快捷构造 ==============

    /**
     * 创建 host (如已存在则返回), 用 HostDefaults 兜底字段.
     */
    protected Host createHost(String ip) {
        Host existing = hostMapper.selectByIp(ip);
        if (existing != null) return existing;
        Host host = new Host();
        host.setIp(ip);
        HostDefaults.apply(host, CreatedSource.MANUAL);
        // 分配 20 位 snowflake id (ASSIGN_ID 策略)
        host.setId(String.valueOf(IdWorker.getId()));
        hostMapper.insert(host);
        return host;
    }

    /**
     * 创建 host 并设置 SSH 端口 (in-JVM 测用, 端口随机).
     */
    protected Host createHostWithSshPort(String ip, int sshPort) {
        Host host = createHost(ip);
        host.setSshPort(sshPort);
        hostMapper.updateById(host);
        return host;
    }

    /**
     * 创建账号, 密码用 {@code sshdProps.password} 加密入库.
     * <p>
     * 配合 in-JVM sshd, SSH 框架解密后能直登.
     */
    protected HostAccount createAccount(String ip, String username, AccountType type) {
        Host host = createHost(ip);
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(host.getIp());
        acc.setUsername(username);
        acc.setPassword(credentialService.encrypt(sshdProps.getPassword()));
        acc.setAccountType(type);
        accountMapper.insert(acc);
        return acc;
    }

    /**
     * 显式指定明文密码 (用于构造"错误密码"场景).
     */
    protected HostAccount createAccountWithPlainPassword(String ip, String username,
                                                          AccountType type, String plainPassword) {
        Host host = createHost(ip);
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(host.getIp());
        acc.setUsername(username);
        acc.setPassword(credentialService.encrypt(plainPassword));
        acc.setAccountType(type);
        accountMapper.insert(acc);
        return acc;
    }

    /**
     * 按 host + port 构造 HostIdentity.
     */
    protected HostIdentity identityOf(String ip, String username) {
        Host host = hostMapper.selectByIp(ip);
        int port = host != null && host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(ip, username, port);
    }
}
