# 药按时 · 报告总目录

12 月 15 日采访使用[三端操作卡与讲解稿](interview-20261215.md)，彩排证据见 [E13](interview-20261214-check.md)。

## 研发节点

| 阶段 | 报告及结论 | 复核入口 |
|---|---|---|
| 0 | [基线恢复与隔离验证](stage-0.md) · 核对本地增量和模型 | [恢复脚本](D:/yaoanshi-workspace/0/restore.py) |
| 1.1 · E07 | [计划启用前筛查异常阻断](stage-1.1.md) · 11 组修复前记录、21 组修复后记录 | [校验清单](D:/yaoanshi-workspace/1.1/hashes.json) |
| 1.2 · E08 | [自报漏筛与草稿转移复现](stage-1.2.md) · 两轮各 28 组，含尚未解决的转移问题 | [复跑说明](stage-1.2-replay.md) |
| 1.3 · E09 | [自报筛查、待核与队列修复](stage-1.3.md) · 两轮各 14 组 | [改动清单](D:/yaoanshi-workspace/1.3/files.md) |
| 1.4 · E10 | [自报转入与启用事务](stage-1.4.md) · 两轮各 24 组转入用例 | [只读比对](D:/yaoanshi-workspace/1.4/compare.py) |
| 1.5 · E11 | [计划换版与同版重复启用](stage-1.5.md) · 两轮各 14 组，复现双 ACTIVE、旧任务残留和打卡不可见，未修复 | [只读比对](D:/yaoanshi-workspace/1.5/compare.py) |
| 1.5 修复 · E12 | [计划换版与重复启用修复](stage-1.5-fix.md) · 唯一生效、未来任务切换、同版幂等通过双轮模拟验证 | [只读比对](D:/yaoanshi-workspace/1.5-fix/compare.py) |
| 1.6 · E14 | [打卡冲突与离线重放](stage-1.6.md) · 同号重试、家属并发、离线冲突选择及失效拒写通过两轮模拟 | [终态](D:/yaoanshi-workspace/ck15/rows.tsv) |
| 1.7 · E15 | [工单并发与部分失败](stage-1.7.md) · 两轮各 8 项隔离 MySQL 验证 | [终态](D:/yaoanshi-workspace/wo17/rows.tsv) |
| 1.8 · E16 | [紧急求助与服务边界](stage-1.8.md) · 紧急留档、工作时段与双岗位首响 | [隔离 A](D:/yaoanshi-workspace/wo18/rows-a.tsv) · [隔离 B](D:/yaoanshi-workspace/wo18/rows-b.tsv) |
| 1.9 · E17 | [OCR 处方漏行、误填与人工复核](stage-1.9.md) · 部分预填、强制核对、补录筛查和人工降级 | [旧版终态](D:/yaoanshi-workspace/ocr19/before-db.log) · [两轮串联](D:/yaoanshi-workspace/ocr19/chain.log) |
| 1.10 · E18 | [用药依从性统计分母](stage-1.10.md) · 已服记录率、患者跨计划摘要和单计划 CSV | [旧版结果](D:/yaoanshi-workspace/ad10/baseline.log) · [独立复算](D:/yaoanshi-workspace/ad10/sql-reconciliation.json) |
| 1.11 · E19 | [隐私与数据权限隔离](stage-1.11.md) · 绑定撤权、专业账号归属、受控附件 | [两库终态](D:/yaoanshi-workspace/p11/results.json) · [存储切换](D:/yaoanshi-workspace/p11/storage.log) |
| 1.12 · E20 | [阶段验收与统一清理](stage-1.12.md) · 11 个业务节点分支模拟验收通过 | [工程结果](D:/yaoanshi-workspace/s12/eng/results.json) · [清理日志](D:/yaoanshi-workspace/s12/cleanup.log) |
| V1.0.0 · E21 | [主线集成与发布验收](v1.0.0.md) · 本地集成候选验收通过 | [独立升级](D:/yaoanshi-workspace/v100/up/upgrade.log) · [患者端单测](D:/yaoanshi-workspace/v100/pt/v100-unit-final.log) |

以上结果来自本机模拟，不能用于推断临床效果。阶段报告按当时版本保存，当前进度查 [progress.txt](../progress.txt)。本机数据和脚本依赖 [辅助目录](D:/yaoanshi-workspace/README.md)，仅查看报告无需启动服务。

### 只读复核

在保留辅助目录的本机执行下列命令，可分别核对修复前 28 组和修复后 14 组配对结果。无需启动服务或安装前端依赖。完整重跑环境见对应报告，两个阶段的断言不同。

```powershell
python D:/yaoanshi-workspace/1.2/compare.py
python D:/yaoanshi-workspace/1.3/compare.py
```

### 如何读懂和补充节点报告

例如，同批自报药物在 [1.2（E08）](stage-1.2.md) 中漏筛，在 [1.3（E09）](stage-1.3.md) 中触发告警。两个阶段的断言都能通过，因为前者验证能否复现缺陷，后者验证修复是否生效。上面的命令只比对已保存的结果，不能证明当前开发版通过了新一轮测试。

新节点沿用本页表格，报告写清以下四项。

1. **结论与边界**　解决了什么，仍有哪些问题，结论适用于哪个版本和环境。
2. **复现条件**　记录提交、本地增量、依赖版本、输入样本和同版脚本入口，注明需要单独恢复的本机资源。
3. **关键证据**　按病例编号关联预期、实际结果和必要的终态记录。能由结构化数据证明的结论无需逐例配图。界面问题保留能看出差异的画面。
4. **验证方式**　分开列出只读复核与重新运行的命令，写明本次实际执行了哪一步。清理时按 [归档约定](../AGENTS.md) 核验保留材料。

## 专项验收与历史汇报

| 主题 | 直接查看 |
|---|---|
| 药师移动工单 · E04 | [药师 Android 验收](pharmacist-android-acceptance-summary.md) |
| 家庭协作 · E05 | [亲情号本地验收](family-account-acceptance-summary.md) |
| 文字识别 · E01 | [RapidOCR 本机验证](D:/RapidOCR/results/validation-summary.md) |
| 语音样本 · T5 | [音频提取与验收记录](T5-voice-sample-report.md) |
| 历史演示 | [试点演示阶段计划汇报](../tmp/stage-plan-report.html) |

## 早期工程记录

以下材料沿用原模块路径，按编写时的版本理解。历史阶段只在进度里有记录的，可在 [progress.txt](../progress.txt) 中搜索 `T1-T5 Release Candidate`、`T7 Android Physical-Device Acceptance` 或 `T8 PR #40 Review Remediation`。

| 范围 | 原始材料 |
|---|---|
| 前端接入 | [患者端接入总结](../frontend/huanzhe/PATIENT_INTEGRATION_SUMMARY.md) · [早期医生 Web 开发总结](../frontend/yisheng/WEB_FRONTEND_SUMMARY.md) |
| 后端测试 | [测试总结](../ops/scripts/test-backend-summary.md) · [测试报告](../ops/scripts/backend-test-report.md) |
| 容器安全 | [扫描报告索引](../ops/docker-security-audit/SECURITY_SCAN_REPORTS.md) · [镜像检查报告](../ops/docker-security-audit/docker-image-security-report.md) |
| 数据库维护 | [SQL 目录清理总结](../ops/sql/CLEANUP_SUMMARY.md) |

## 工程审查

[后端架构原报告](backend_v2_architecture_compliance_report.md) · [安全原报告](security_best_practices_report.md) · [竞赛证据编号](../比赛相关/02-批注与证据.md)


2026-12-12 在 `codex/sec-005-ai-data-boundary` 的 `ead0620` 加本地增量上静态核对。下列报告保留原文，文件路径以当时的仓库根目录为起点。原行号、绝对路径、命令和验收状态只描述当时环境。正式接口以[后端契约](<../Standard document/BACKEND_STRUCTURE.md>)为准，当前执行状态见[本树进度](../progress.txt)。

## [后端架构报告](backend_v2_architecture_compliance_report.md) · 2026-03-08

| 原编号 | 本次核对 |
| --- | --- |
| ARC-001 | 原报告列出的 [AppAuthController](../backend-v2/src/main/java/com/medicine/api/controller/AppAuthController.java) 和 [AppPatientController](../backend-v2/src/main/java/com/medicine/api/controller/AppPatientController.java) 已使用具名 DTO 或明确的布尔返回值。原动态 Map 问题在所列接口中未再发现。 |
| ARC-002 | 后端契约已列出家庭绑定的 GET、POST 和 DELETE。创建进入待接受邀请流程，旧报告所述文档缺项已补。 |
| ARC-003 | 兼容登出接口使用 `AppLogoutRequest`。另有基于 Cookie 的会话登出接口，不能套用旧请求体。 |
| ARC-004 | 现有 `infrastructure/ai`。当前分层约定未要求独立顶层 `app` 包，不能据此判定违规。 |
| ARC-005 | [AI HTTP 客户端](../backend-v2/src/main/java/com/medicine/infrastructure/ai/HttpAiUpstreamClient.java) 已分离。存储实现和通知 WebSocket 处理器仍位于 service 下。后续修改这些模块时按实际依赖审查，未做全量架构验收。 |

## [安全报告](security_best_practices_report.md) · 最近一次原文更新 2026-08-22

| 原编号 | 本次核对 |
| --- | --- |
| SEC-001 | 通知控制器有 socket-ticket 入口，WebSocket 注册读取允许来源配置。未验证运行环境的具体配置或票据行为。 |
| SEC-002 | 三端代码可见会话刷新路径。旧报告的合并记录不能证明本次客户端、浏览器或设备复验通过。 |
| SEC-003 | 原报告点名的 [healthDataService](../frontend/huanzhe/src/services/healthDataService.ts) 与 [userDataService](../frontend/huanzhe/src/services/userDataService.ts) 未发现直接使用 localStorage、sessionStorage 或 console。范围仅限这两个文件。 |
| SEC-004 | [默认配置](../backend-v2/src/main/resources/application.yml) 关闭 API 文档和 Swagger UI。未复核部署覆盖项、密钥或对外可见性。 |
| SEC-005 | [AiChatService](../backend-v2/src/main/java/com/medicine/service/ai/AiChatService.java) 已有同意校验、脱敏和审计调用。原报告记录的是 T8 候选验证。本地 main 为 `8f0577c`，其历史不包含 `ead0620`，不能据此推断远端 PR 或等效改动的集成状态。 |

本轮只核对源码、契约和本地 Git 记录，未重新执行安全审计、运行测试或查询远端。需要发布结论时应在目标版本按[测试门禁](../TESTING.md)重新验证。

## 其他材料

[T5 语音样本报告](T5-voice-sample-report.md)记录六个本地样本的音频提取和当时验收范围，不代表当前转写准确率。目录中的专题会前研究材料不属于软件验收依据。
