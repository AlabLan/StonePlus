-- V33: 服务集类别重划为 8 类 (APP/GATEWAY/DB/CACHE/MQ/SEARCH/REGISTRY/OTHER)
-- 变化: PROXY → GATEWAY (语义更准), 新增 SEARCH / REGISTRY (企业环境常见中间件,
-- 预置避免后续每加一类都要代码+迁移). 数据迁移只有 PROXY 一条映射.
-- 迁移语义见 TopoServiceCategory javadoc (固定枚举 + 收编规则).

UPDATE topo_service SET category = 'GATEWAY' WHERE category = 'PROXY';
