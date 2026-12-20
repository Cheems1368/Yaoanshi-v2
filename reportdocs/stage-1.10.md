# 研发 1.10 · 用药依从性统计分母

2026-12-17，`D:/yaoanshi`，`codex/sec-005-ai-data-boundary`，基线 `2240c8c18add220881ee581cdae10f5f2b5ad3ff` 加工作区改动。团队模拟分支验证通过，未提交、集成或部署。[受测文件清单](D:/yaoanshi-workspace/ad10/source-sha256.txt) · [证据哈希](D:/yaoanshi-workspace/ad10/SHA256SUMS.txt)

## 结论

药师查看的是**已服记录率**。每个到期有效剂次计一次，分子只认与任务最终指针匹配的唯一有效已服记录。漏服、跳过、未记录和异常待核均保留在分母中。统计区间按北京时间含今天的近 7 天或 30 天，截止到服务器查询时刻。患者详情跨计划汇总，面板和 CSV 限所选计划。未来任务预览单独加载。

| 合成场景 | 旧版结果 | 当前结果 |
|---|---|---|
| 一次已服，另六次未到期 | 1/7，14.29% | 1/1，100.00% |
| 已服、明确漏服、到期未记、未到期和取消各一条 | 1/5，20.00% | 1/3，33.33%，未记录 1 次 |
| 没有到期有效剂次 | 空集返回 0.00% | 页面暂无数据，JSON 为 null，CSV 比例为空 |
| 一个已到期但未记录的剂次 | 未测 | 0/1，0.00%，漏服 0 次 |
| 已服和跳过各一条 | 未测 | 1/2，50.00% |

[旧版浏览器请求](D:/yaoanshi-workspace/ad10/browser-before.log)显示预览与报表均使用 12 月 17 日至 23 日。[旧版 Java 与 MySQL 结果](D:/yaoanshi-workspace/ad10/baseline.log)复现了前两组错误及空集。旧版以北京时间中午独立复算。新版固定 12 月 17 日 02:00:03，含截止秒、排除下一秒，按相同业务场景重建合成数据，未使用同一批物理行。

换版样本中，当前计划两段均为 1/10，另有 2 次未记录、7 次异常待核。计入旧计划后，患者近 7 天为 2/11（18.18%），近 30 天为 2/13（15.38%）。患者原记录被家属更正后仅计一次，双方同时有有效记录则待核。测试还覆盖软删除、无效指针、未知结果、跨租户与其他责任药师拒绝访问。

## 验证与限制

- [修复前 21 项中 3 项失败](D:/yaoanshi-workspace/ad10/before.log)。增加家属样本复跑时发现[测试装配歧义](D:/yaoanshi-workspace/ad10/final-b.log)，已在单测中显式构造服务并共用同一个任务 Mapper。最终 [A 库定向 33 项](D:/yaoanshi-workspace/ad10/passed-a.log)和 [B 库全量 316 项](D:/yaoanshi-workspace/ad10/passed-b.log)均通过，零跳过，JaCoCo 达标。全量包含 1.7–1.9 的 19 项隔离 MySQL 回归。
- [A 库响应](D:/yaoanshi-workspace/ad10/responses-24651.json)和 [B 库响应](D:/yaoanshi-workspace/ad10/responses-24656.json)各含 10 个计划窗口和 4 个患者窗口。[独立 SQL 结果](D:/yaoanshi-workspace/ad10/sql-reconciliation.json)逐项一致。留存响应来自加入家属样本的那轮，随后仅修正单元测试装配，最终回归未覆盖原响应文件，重新核对了留存样本。
- [药师端构建](D:/yaoanshi-workspace/ad10/build.log)通过，保留已有大包提示。[Chromium 两轮](D:/yaoanshi-workspace/ad10/browser-real.log)各 8 组通过，覆盖上海及洛杉矶浏览器时区、1440/1024/390 像素布局、切换时旧响应晚到、失败重试、阻止过期下载和 CSV 逐字节比对。[患者摘要](D:/yaoanshi-workspace/ad10/patient-summary.png) · [计划报表](D:/yaoanshi-workspace/ad10/plan-report-30.png) · [零分母](D:/yaoanshi-workspace/ad10/plan-report-no-data.png)
- 数据库和查询使用真实 MySQL 8.0.42、Flyway、Mapper 与 Spring MockMvc。浏览器回放上述响应，登录、任务预览及其他非统计数据用替身。未验证真实院方登录、生产负载、原生端或临床效果。未改变打卡、提醒或库结构。不能由登记比例推断真实服药或按时服药。旧 CSV 前六列位置保留，含义已更新并追加五列，严格限定六列的外部读取方需同步调整。

## 复跑和 1.12 交接

1. 在同版工作区核对文件哈希，准备新的空运行目录 `$run`，从 [ad10](D:/yaoanshi-workspace/ad10/) 取 mysql.ps1、baseline.ps1、Baseline.java、compare_adherence.py、browser.mjs。先检查端口、磁盘及目录联接。PowerShell 7 执行 `& "$run/mysql.ps1"`，只用独立回环测试库。
2. 在 backend-v2 设置 `$env:ADHERENCE_EVIDENCE_DIR=$run` 和 `$env:ADHERENCE_MYSQL_PORT='24651'`，执行 `mvn -o "-Dtest=AdherenceMySqlTest,AdminMedicationPlanServiceTest,AdminPatientServiceTest" test`。换为 24656，另设 `$env:WORK_ORDER_MYSQL_TEST='true'`、`$env:WORK_ORDER_18_MYSQL_PORT='24631'`、`$env:PRESCRIPTION_REVIEW_MYSQL_PORT='24641'`，执行 `mvn -o verify`。在停库前执行 `python "$run/compare_adherence.py"`。复现旧版可在根目录执行 `& "$run/baseline.ps1"`，取 2240c8c 的服务、Mapper 与建表脚本，在 A 实例新建 before10。
3. 在 frontend/pharmacist 执行 `npm.cmd run build -- --outDir "$run/ui-dist"`，设 `$env:ADHERENCE_DIST="$run/ui-dist"`，执行 `node "$run/browser.mjs" "$run/responses-24651.json" "$run/responses-24656.json"`。旧前端反例使用核验后的 before-dist 和 `--baseline`。完成后执行 `& "$run/mysql.ps1" -Stop`。
4. 本轮 24621、24631、24641、24651、24656、24653 和 19090 均无监听。按用户决定保留五套已停测试库约 937 MiB、构建副本和中间日志，纳入 1.12 验收通过后的统一清理。保留反例、复跑入口、核对结果及关键画面。工作区测试源以仓库为准，辅助目录同名 Java 草稿不用于复跑。
