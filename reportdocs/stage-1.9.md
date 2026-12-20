# 研发 1.9 · OCR 处方漏行、误填与人工复核

2026-12-17，`D:/yaoanshi`，`codex/sec-005-ai-data-boundary`，基线 `8599e061f005892e4207cdf9530aa15a6de03dde` 加本次工作区修改。**团队模拟分支验收通过**。未提交、集成或部署。[受测文件与样本哈希](D:/yaoanshi-workspace/ocr19/source-sha256.txt) · [29 项证据和复跑文件哈希](D:/yaoanshi-workspace/ocr19/SHA256SUMS.txt)

## 修复前后

| 检查 | 修复前 | 当前工作区 |
|---|---|---|
| 两行处方 | 旧解析器和确认服务、真实 MyBatis 处方读写、独立 MySQL。只加宽第二行药名框使其跨列，分数仍为 0.99。对照组确认 2 条，异常组只确认 1 条，两者均为已确认。[旧版终态](D:/yaoanshi-workspace/ocr19/before-db.log) | 局部歧义保留可靠项并提示可能遗漏。两套库均验证原图申报 2 条而只交 1 条时，明细、状态、筛查不变。补录后命中测试规则，确认风险再提交，最终 2 条有效，筛查为 CONFIRMED_CONTINUE。 |
| 字段与版式 | [解析器首轮 4 个失败](D:/yaoanshi-workspace/ocr19/com.medicine.service.ocr.PrescriptionOcrParserTest.txt)，另有[孤立跨列药名](D:/yaoanshi-workspace/ocr19/red-name.log) | 覆盖低分、跨列、重复表头、分段与标签混排、字段冲突和页脚。低分或冲突字段留空，规格不代替剂量。无法可靠识别时转人工。 |
| 提交与原图 | [13 项无效声明](D:/yaoanshi-workspace/ocr19/before-confirm.log) 未按要求拒绝。[3 个链接场景](D:/yaoanshi-workspace/ocr19/before-url.txt) 复用了过期链接。 | 所有待复核处方须原图计数并逐条核对。旧客户端缺声明时拒绝提交。药师详情按租户文件重新签名，失败可重试或驳回。确认与驳回竞争只允许一个成功，终态不得覆盖。 |

## 验证结果

- Java 21、MySQL 8.0.42。B 库[定向 52 项](D:/yaoanshi-workspace/ocr19/final-b.log)，A 库[全量 302 项](D:/yaoanshi-workspace/ocr19/final-a.log)，均零失败零跳过，全量 JaCoCo 通过。两轮分别包含 4 项处方 MySQL 测试，核对缺行、人工补录、DDI、停服恢复、异常回滚和并发终态。全量另含 1.7、1.8 的 15 项隔离库回归。终态导出含调试复跑，最终两批为 [A 库 11–16](D:/yaoanshi-workspace/ocr19/rows-24641.tsv) 和 [B 库 7–12](D:/yaoanshi-workspace/ocr19/rows-24646.tsv)，不按累计行数计算样本量。
- [离线 RapidOCR 两轮](D:/yaoanshi-workspace/ocr19/real.log) 分别先停服请求，再启动识别同一张模拟打印处方、90° 旋转图和空白图。两轮均识别氨氯地平片（5mg/片、每日一次）和二甲双胍片（0.5g/片、每日两次）。两行剂量、途径和疗程均为空，旋转图不支持，空白图无文字，均无错误预填。这里只验证这组输入。
- [串联两轮](D:/yaoanshi-workspace/ocr19/chain.log) 使用真实模型、上传服务、药师 Chromium 页面、Spring MockMvc 控制器和真实数据库。浏览器通过标准输入输出转交详情和确认请求，A 库 16、B 库 12 均回读 2 条已确认明细，缺失字段保持空。身份、文件存储和页面列表用替身，未经过生产网关。
- [浏览器交互两轮](D:/yaoanshi-workspace/ocr19/browser.log) 使用模拟 HTTP，验证历史草稿、计数变化、增删改、重开、放大后 Esc、DDI 前后提交内容相同、图片失败重试、手工录入和冲突刷新。[缺行](D:/yaoanshi-workspace/ocr19/partial.png) · [补录核对](D:/yaoanshi-workspace/ocr19/review.png) · [原图重试](D:/yaoanshi-workspace/ocr19/retry.png)
- [患者单测 26 项](D:/yaoanshi-workspace/ocr19/patient-unit.log)、[患者构建](D:/yaoanshi-workspace/ocr19/patient-build.log)和[药师构建](D:/yaoanshi-workspace/ocr19/pharmacist-build.log)通过，保留已有包体提示。两个 E2E、五个演示辅助脚本及 PowerShell 冒烟脚本通过语法检查。旧脚本关联共享服务和固定端口，未对演示环境运行。

## 复跑与限制

1. 在同版工作区还原上述文件和本机依赖，核验哈希。将 [mysql.ps1](D:/yaoanshi-workspace/ocr19/mysql.ps1)、[rows.ps1](D:/yaoanshi-workspace/ocr19/rows.ps1)、[real.ps1](D:/yaoanshi-workspace/ocr19/real.ps1)、[Real.java](D:/yaoanshi-workspace/ocr19/Real.java)、[browser.mjs](D:/yaoanshi-workspace/ocr19/browser.mjs)、[chain.ps1](D:/yaoanshi-workspace/ocr19/chain.ps1)、[Chain.java](D:/yaoanshi-workspace/ocr19/Chain.java) 和 [chain.mjs](D:/yaoanshi-workspace/ocr19/chain.mjs) 放在新的空运行目录，以下用 `$run` 指代。先查端口、目录联接和磁盘，再在项目根目录用 PowerShell 7 执行 `& "$run/mysql.ps1"`。只在独立回环测试实例运行。
2. 在 backend-v2 设置 `$env:PRESCRIPTION_REVIEW_MYSQL_PORT='24646'`，执行 `mvn -o "-Dtest=PrescriptionOcrParserTest,RapidOcrServiceTest,AppPrescriptionServiceTest,AdminPrescriptionServiceTest,PrescriptionControllerTest,PrescriptionReviewMySqlTest" test`。再设置 `$env:PRESCRIPTION_REVIEW_MYSQL_PORT='24641'`、`$env:WORK_ORDER_MYSQL_TEST='true'`、`$env:WORK_ORDER_18_MYSQL_PORT='24631'`，执行 `mvn -o verify`。如需复现旧版，用 [before.ps1](D:/yaoanshi-workspace/ocr19/before.ps1) 和 [Before.java](D:/yaoanshi-workspace/ocr19/Before.java) 在项目根目录另建 before19 测试库。脚本取 8599e06 的解析与确认相关类，其他依赖复用同版构建，身份和筛查使用替身。
3. 在患者端运行 `npm.cmd run test:unit:ci`，两端分别运行 `npm.cmd run build`。药师端运行 `node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 24643 --strictPort`。从根目录串行执行 `& "$run/real.ps1" > "$run/real.log"`、`node "$run/browser.mjs"`、`& "$run/chain.ps1"` 和 `& "$run/rows.ps1"`。19090 与 Java 测试共用，不能并行。结束后停止预览并执行 `& "$run/mysql.ps1" -Stop`。
4. 本次 19090、24621、24631、24641、24643、24646 均已释放。自动审批以策略限制拒绝清理临时数据库、编译副本和运行日志，四个已停止的数据目录约 748 MB，留在本机 ocr19。不要在原目录直接复跑。

药师声明仅校验提交一致性，不独立证明原图条数或实际阅读。完全未生成文字框的药行、药师少报且勾选、未标识页脚等仍需人工防范。未评估真实药师发现率、真实院方流程、原生设备、实际对象存储签名服务或临床效果。DDI 延续现有处方内规则范围。新旧请求不兼容，上线需同步更新调用方，无数据库迁移。
