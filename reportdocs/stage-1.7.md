# 研发 1.7 工单并发与部分失败

2026-12-15，当前工作树 `D:/yaoanshi`，分支 `codex/sec-005-ai-data-boundary`，基线 `726b998e4a66530c39e0e3f3c76665d4a39e75b0` 加本次工作区差异。验证使用团队模拟数据。

## 修复与结果

- 修复前的 21 项定向测试中，医生决策和患者补充回复的加锁断言各失败一项。修复后 21 项全部通过。两条路径现在与已有专业端写入口共用行锁，锁后读取工单状态。同一药师重复认领只读回详情。
- 隔离 MySQL 8.0.42、Flyway V17。两轮各通过 8 项，覆盖竞争认领及重试、双医生决策、医生回复与决策、患者回复与决策、升级与关闭、回复与驳回、事件写入失败和整体回滚。核对状态、事件顺序及通知记录。患者端推送失败后保留站内通知，专业端记录投递失败。
- 后端 `mvn -o verify` 通过 250 项及覆盖率门禁。患者、药师和医生 Web 构建通过。
- Chromium 使用模拟 API 各跑两轮，覆盖患者补充回复、药师桌面回复和医生移动决策。模拟晚到请求收到 `40011` 后，三个页面均读回已关闭状态并保留文字草稿。医生待办列表同步刷新。

## 复跑与限制

- 在隔离 MySQL 实例创建空库 `workorder17`，监听 `127.0.0.1:24621`。从 `backend-v2` 设置 `WORK_ORDER_MYSQL_TEST=true`，执行 `mvn -o "-Dtest=HelpOrderMySqlTest" test`。该用例仅连接固定的本机隔离库，保留模拟记录，并在事件故障用例结束时移除测试触发器。
- 原始证据见 [验证日志](D:/yaoanshi-workspace/wo17/verify-final.log)、[第二轮日志](D:/yaoanshi-workspace/wo17/mysql-repeat.log) 与 [数据库终态](D:/yaoanshi-workspace/wo17/rows.tsv)。终态文件保留同一隔离库中的早期和最终样本。
- 在患者、医生、药师项目目录分别用 `npm run preview -- --host 127.0.0.1 --port <端口> --strictPort` 启动 24622、24623、24624，再运行 [浏览器脚本](D:/yaoanshi-workspace/wo17/browser.mjs)。结果见 [浏览器日志](D:/yaoanshi-workspace/wo17/browser.log)。
- 数据库测试走 Spring 事务代理和真实 Mapper，使用模拟身份和 WebSocket 网关。原生设备、真实网关、生产负载，以及完整的家属授权、附件故障和自报待核跨端并发留待后续回归。
