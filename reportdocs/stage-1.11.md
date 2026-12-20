# 研发 1.11 · 隐私与数据权限隔离

2026-12-17，`D:/yaoanshi`，`codex/sec-005-ai-data-boundary`，基线 `9d4cbffd853c544f31e596e336873fc5bfd905d3` 加工作区改动。合成数据分支验证通过。未提交、集成或部署。无数据库迁移。[受测代码清单](D:/yaoanshi-workspace/p11/source-sha256.txt) · [结构化结果](D:/yaoanshi-workspace/p11/results.json) · [证据哈希](D:/yaoanshi-workspace/p11/SHA256SUMS.txt)

## 权限变化与验证

| 场景 | 原行为或风险 | 本轮验证 |
|---|---|---|
| 本人和家属 | 旧下载直链不经过照护关系检查 | 每次读取检查业务归属和当前绑定。另一患者、缺少绑定号、双方解绑和同患者重绑后旧路径均被拒绝。患者本人仍能查看。 |
| 邀请与撤权 | 已登录设备、待同步记录可能沿用旧关系 | 待确认、拒绝、取消、过期、被替代的邀请均不授予照护权限。双家属解绑一方，另一方仍可接收。旧队列不得使用新绑定补交。 |
| 药师 | 基线处方及部分计划入口仅按租户取数，已指定责任药师的待处理工单仍可被其他药师查看 | 处方列表、计数、详情、附件、复核及关联筛查按患者归属限制，未认领范围保留。工单独立核对责任人。非责任药师查已分配紧急留档返回 40010，归档也拒绝。 |
| 医生 | 升级、指派及工单状态决定查看范围 | 升级前和改派后拒绝原医生，指派期间可读取语音分段，不能查看处方原图。保留本租户未指派的升级队列。 |
| 身份与通知 | 旧 bearer 解析未区分 JWT 用途，专业端订阅未按租户隔离 | 检查令牌用途和业务域，按当前租户、目标、工单及家庭关系过滤推送和补拉。第二测试租户无法读取第一租户处方。 |
| 敏感字段 | 处方历史记录保存过直链，附件处理日志存在对象标识 | 忽略旧 public_url，登记校验对象归属和长度。回归资料证件处理、AI 特定标识脱敏、审计和授权测试。未进行全面匿名化或生产日志审计。 |

基线判断来自同版代码及历史测试。保留了[旧紧急留档预期与新行为冲突的日志](D:/yaoanshi-workspace/p11/legacy-emergency.log)，原测试允许非责任药师读取但不可归档。现分别检查拒绝读取和归档。未将这条日志当作修复前线上复现。

## 验证结果

- [A 库 verify](D:/yaoanshi-workspace/p11/a.log) 和 [B 库 clean verify](D:/yaoanshi-workspace/p11/b.log) 各 337 项通过，零跳过，JaCoCo 门禁均通过。每轮含 [5 项隐私集成测试](../backend-v2/src/test/java/com/medicine/service/app/PrivacyMySqlTest.java) 以及 1.7 至 1.10 的 20 项 MySQL 回归。隐私库和统计库分 A、B，其他历史节点复用各自独立的隔离库。
- MySQL 8.0.42、Spring Security、MockMvc、测试签发 JWT 和独立 MinIO 串联。并发测试在同一事务提交代打卡、资料更新和工单，观察解绑等待数据库锁。解绑后重复写入拒绝。独立 SQL 检查两库均为 UNBOUND，保留 3 类历史归因、1 条最终有效打卡、1 张工单及 1 条提交通知。
- [存储切换](D:/yaoanshi-workspace/p11/storage.log) 中同一合成对象旧签名从 200 变为 403，新凭据读取 200。用独立目录和相同镜像更换签发凭据。受控读取校验 200、206、416 和禁止缓存。存储测试采用合成字节，播放检查另用浏览器媒体样本。
- [Chromium 两轮共 12 组](D:/yaoanshi-workspace/p11/browser-final.log) 使用三端实际构建，登录、业务 API 和 WebSocket 使用模拟响应。覆盖桌面和移动端认证下载、图片解码、音频元数据、拒绝外部直链、切换账号、断网期间写入模拟待同步缓存后重绑、[家属查看](D:/yaoanshi-workspace/p11/family-active.png)与[撤权后清理](D:/yaoanshi-workspace/p11/family-revoked.png)。离线期间未收到撤权事件的设备在重连时校验。
- 患者 [32 项单测](D:/yaoanshi-workspace/p11/frontend-patient-unit.log)及 [lint](D:/yaoanshi-workspace/p11/frontend-patient-lint.log) 通过。[患者](D:/yaoanshi-workspace/p11/frontend-1-build.log)、[药师](D:/yaoanshi-workspace/p11/frontend-2-build.log)、[医生](D:/yaoanshi-workspace/p11/frontend-3-build.log) Web 构建均通过。[患者 Android](D:/yaoanshi-workspace/p11/frontend-android-1-local.log) 1 项、[药师 Android](D:/yaoanshi-workspace/p11/frontend-android-2-local.log) 3 项 JVM 单测及 Java 编译通过。离线 Gradle 缺依赖，临时初始化脚本从本机 Maven 与 Gradle 安装目录取同版本库，未改工程依赖。

## 切换和限制

- 三端与后端同步升级。家属提交及更正打卡需携带原 careBindingId，受控附件地址使用 bindingId 查询参数。旧版未登记上传应重新申请上传。旧无用途 JWT 需通过有效刷新会话换发，无法刷新则重新登录。
- 生产切换前须确认桶私有，停用旧 GET 签发凭据或等效权限，并实测旧地址拒绝。只上线业务代码不能收回存储直链。回退包也需保留受控读取与权限检查，不恢复旧直链。已下载到设备的内容和已发出的消息无法追回。
- 未接入院方身份系统、真实网关和生产存储，未验证真机播放、锁屏行为、备份恢复或负载。患者端仍使用既有默认租户，第二租户对照不代表完成多院部署验收。授权失效依赖当前业务关系与令牌验证，本次未改造为全局会话即时吊销系统。

## 复跑与 1.12 交接

从 [p11](D:/yaoanshi-workspace/p11/) 将 mysql.ps1、verify.py、check.py、browser.mjs、android-local.init.gradle 复制到独立空目录 `$run`。先按原哈希核对源码与脚本，确认镜像、端口、磁盘和目录联接。脚本使用本机 D:/yaoanshi 及 127.0.0.1。不要将原始证据作为输出目录。

1. PowerShell 7 运行 `& "$run/mysql.ps1"`，依次运行 `python "$run/verify.py" a verify`、`python "$run/verify.py" b clean verify` 和 `python "$run/verify.py" | Tee-Object "$run/storage.log"`。脚本只使用固定的本地 MinIO 镜像和独立生成的测试凭据。
2. 在患者端运行 `npm.cmd run test:unit:ci`、`npm.cmd run lint`。在三端分别运行 `npm.cmd run build`。两端 Android 目录执行 `.\gradlew.bat --offline --no-daemon -I "$run/android-local.init.gradle" :app:testDebugUnitTest :app:compileDebugJavaWithJavac`。在工程根运行 `node "$run/browser.mjs" > "$run/browser-final.log"`。
3. 原版 check.py 除数据库核对还会生成本轮清单。复跑时按原清单文件名保存前端输出，旧断言日志从原目录取件并核对原哈希。仅在新目录执行 `python "$run/check.py"`，最后执行 `& "$run/mysql.ps1" -Stop` 并复核端口。不得用复跑清单覆盖历史清单。
4. 本轮 24621、24631、24641、24651、24656、24661、24662、24663、24664 无监听。七套已停 MySQL、存储数据和中间日志等共约 1302 MiB，另有 17 个已停 p11-storage 容器。1.12 验收后按归属清理，不导出容器环境。Docker Desktop 保持运行。
