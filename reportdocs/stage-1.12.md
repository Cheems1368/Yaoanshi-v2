# 研发 1.12 · 阶段验收与统一清理

2026-12-18，`D:/yaoanshi`，`codex/sec-005-ai-data-boundary`，候选 `19e0bf69bdf50acf2240fc6369bf2e01de159224` 加本地差异。**阶段 1 的 11 个业务节点通过分支模拟验收，清单内资源已回收。** 仅限本机合成数据。未做主线集成、部署、真机、多院或临床验证。

## 版本与工程门槛

- [恢复脚本](D:/yaoanshi-workspace/s12/snapshot/restore.py) 从 Git 和增量包还原候选，记录换行差异。[独立复核](D:/yaoanshi-workspace/s12/snapshot/restore-final.log) 比对 4,844 个工程文件和 3 个模型。未跟踪演示素材单列哈希，复跑仍需原件。[受测源码](D:/yaoanshi-workspace/s12/eng/source-check.json) 901 项一致，[运行包比对](D:/yaoanshi-workspace/s12/eng/jar-compare.json) 478 项一致，比较对象为工作区构建与第二轮 clean verify。跨端运行采用同提交独立构建，[对比](D:/yaoanshi-workspace/s12/runtime.json) 发现 13 份文本仅换行不同，独立包不含本机 application-local.yml，类与依赖一致。
- [后端 A、B 轮](D:/yaoanshi-workspace/s12/eng/results.json) 各 337 项，零失败、错误或跳过，JaCoCo 行覆盖率 76.8741% 和 76.8551%。每轮包含 25 项 MySQL 测试。依从性、隐私各用两库，工单、紧急边界和处方测试两轮分别复用本节点的隔离库。
- 患者端 32 项单测与 lint、三端 Web 构建通过。[Android](D:/yaoanshi-workspace/s12/eng/android-results.json) 强制重跑两端编译和 JVM 测试，患者 1 项、药师 3 项均通过。三端附件浏览器测试使用模拟 API 和 WebSocket，单独计 12 组。

## 分节点证据

| 节点 | 结果与核对入口 |
|---|---|
| 1.1～1.5 | 两轮各完成筛查 14 组、转入 24 组、药师 DDI 21 组和家庭协同。每轮另通过 14 组换版、6 组边界、09:00 对照及故障回滚。[双轮复核](D:/yaoanshi-workspace/s12/early/verify-candidate.log) 中 14 个病例上午与晚间的首日待服量相差每药 1 次，按计划时间和药品数核对，早于生效时间的剂次不生成。首轮原汇总保留筛查首次失败，[补跑](D:/yaoanshi-workspace/s12/early/round1-screen.log) 14 组通过。[首轮单患者串联](D:/yaoanshi-workspace/s12/early/round1-loop-L01/L01.json) 从自报、药师确认、草稿转入、重复启用、换版到补记旧计划剂次，7 天与 30 天均为 1/2，与两份计划 CSV 合计一致。[第二轮独立患者](D:/yaoanshi-workspace/s12/early/round2-loop-L02/L02.json) 得到相同结果。 |
| 1.6 | 两套独立库验证患者与家属竞争、同号重试、丢回执、离线冲突选择和任务失效。[D 轮](D:/yaoanshi-workspace/s12/chain/round-d/checkins.log) 和 [E 轮](D:/yaoanshi-workspace/s12/chain/round-e/checkins.log) 的家属操作后，7 天、30 天均为 2/7，独立 SQL 一致。解绑后重绑自动补写 0 条，旧绑定号返回 PATIENT_ACCESS_REVOKED。 |
| 1.7～1.8 | 后端每轮 15 项。真实服务的 [D 轮](D:/yaoanshi-workspace/s12/chain/round-d/help-boundary.log) 与 [E 轮](D:/yaoanshi-workspace/s12/chain/round-e/help-boundary.log) 重复认领均成功，医生并发决策一胜一冲突，普通工单关闭、双岗位首响有效。紧急留档拒绝普通处理且仅归档一次。[三端移动页面](D:/yaoanshi-workspace/s12/chain/round-e/help-mobile.log) 验证附件、回复、驳回、关闭、升级、医生采纳和患者查看结论。[F 轮](D:/yaoanshi-workspace/s12/chain/round-f/help-mobile.log) 独立重验通过。 |
| 1.9 | [本地识别](D:/yaoanshi-workspace/s12/rx/real.log) 两轮均识别两行，停服、空白图与旋转图未误填。[药师浏览器](D:/yaoanshi-workspace/s12/rx/browser.log) 验证逐条勾核、漏行补录、风险确认、原图重试和冲突。[两库串联](D:/yaoanshi-workspace/s12/rx/final.txt) 使用真实 OCR、MockMvc、MySQL 和身份及存储替身，两条均复核通过，剂量、途径、疗程均为空。另跑 4 项处方 MySQL 测试通过。 |
| 1.10 | [独立 SQL](D:/yaoanshi-workspace/s12/eng/sql-reconciliation.json) 两库各 14 个窗口与 API 一致。用两份实际接口响应回放[药师页面及下载](D:/yaoanshi-workspace/s12/ad-browser.log)，按患者跨计划和所选计划分别对账。已服记录率不代表实际服药率。 |
| 1.11 | 两库绑定终态 UNBOUND，均保留 3 类资源审计、1 条有效打卡、1 个工单和 1 条工单通知。[MinIO](D:/yaoanshi-workspace/s12/eng/storage.log) 原签名切换前 200、停用后 403，新签名读取原对象 200。 |

## 复跑与限制

参见[筛查与换版复跑](D:/yaoanshi-workspace/s12/early/README.md)和[打卡与求助复跑](D:/yaoanshi-workspace/s12/chain/README.md)。隔离环境的患者代理保留同源 Host。旧脚本的队列标签改为“高风险”，数据库仍核对 URGENT。医生处理结论按 resolutionNote 核对，服务时段说明单独读取。1.9 原图按 1.11 受控下载接口适配。以上仅更改测试装配及断言，未调整业务代码。

从工程根运行 `python D:/yaoanshi-workspace/s12/snapshot/restore.py <全新短路径>`，只用于恢复核验。实际执行前核实本机依赖、候选源码、隔离库归属、端口和目录联接。所有测试在新目录执行，不以历史目录接收输出。

1. 将 [工程入口](D:/yaoanshi-workspace/s12/eng/backend.ps1) 与同目录 mysql.ps1、verify.py、check.py、browser.mjs 和 android-local.init.gradle 复制到新运行根下的 eng。按 [1.11](stage-1.11.md) 准备本地镜像和前端环境，在项目根执行 `& "$run/backend.ps1" -KeepDatabases`。在停库前执行 `python D:/yaoanshi-workspace/s12/compare_adherence.py --evidence-dir "$run"`。将 [统计页面脚本](D:/yaoanshi-workspace/s12/browser.mjs) 放到新运行根，按 [1.10](stage-1.10.md) 传入两份 responses 文件。
2. 保持 eng 隔离库运行，在工程根执行 `python "$run/verify.py" > "$run/storage.log"`、`node "$run/browser.mjs" > "$run/browser-final.log"` 和 `python "$run/check.py"`，逐项核对退出码。按 [处方复跑说明](D:/yaoanshi-workspace/s12/rx/README.md) 使用相邻 rx 目录。OCR 只接受 19090，和后端测试串行。最后执行 `& "$run/mysql.ps1" -Stop` 并核实端口。
3. 历史 1.2、1.3、1.4、1.5 和 1.5-fix 的 compare.py 只读比对通过。[原始证据清点](D:/yaoanshi-workspace/s12/before.json) 核对 691 项哈希。1.4、1.5-fix 的旧环境校验遇到当前 JAR 或源码版本差异，未重建这两套历史运行环境。旧反例与候选回归分别保存。

## 统一清理与交接

[冻结清单](D:/yaoanshi-workspace/s12/preview.json) 逐项核对路径、目录联接、文件哈希及容器挂载。[执行日志](D:/yaoanshi-workspace/s12/cleanup.log) 记录回收 67 个路径、25 个已停容器，文件逻辑大小 5,370,568,967 字节。同期 D 盘可用空间增加 5,436,366,848 字节，包含其他进程和文件系统变化。wo18 原登记的三个临时库清点时已不在目录内，未计入本轮。清单为一次性记录，勿重复应用。

清理后 67 个目标和 25 个容器均无残留，本轮端口无监听。Docker Desktop 保持运行。保留受测独立 JAR、恢复增量、同版脚本、历史反例、关键画面、结构化终态和联接。未处理用户资料、演示环境、OCR 或 T9 工作树。五组历史只读比对、早期双轮检查与打卡求助复核均通过，[清理后清点](D:/yaoanshi-workspace/s12/after.json) 691 项历史哈希无差异。执行时另核对 339 个链接与 540 条哈希，两套清单范围重叠，不累加。下一阶段为研发 2 医院流程。
