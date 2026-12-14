# E13 · 三端采访彩排

2026-12-14，Windows 本机，分支 `codex/sec-005-ai-data-boundary`，业务版本 `92c8252`，演示工具 `2377265`。结论仅适用于模拟患者和本机浏览器。操作步骤见[采访操作卡](interview-20261215.md)。

## 版本与恢复

提交前基线 `ead0620` 加 291 个新增或修改文件、4 个删除项。恢复时第一次遇到已移动报告的旧换行路径，第二次因中断副本已部分转换出现 247 项差异。新映射按原文件换行计算，保留原清单和哈希。独立恢复后 4,805 个文件、3 个模型零差异。2,179 个素材只核对原位哈希，不含在压缩包内，私有配置与运行依赖另备。同盘快照不能抵御磁盘损坏。

在原仓库根目录用 [恢复脚本](D:/yaoanshi-workspace/i14/restore.py) 和 [清单](D:/yaoanshi-workspace/i14/manifest.json) 重建提交前基线。指定未占用的短目录，避免 Windows 长路径。示例为 `python D:/yaoanshi-workspace/i14/restore.py D:/yaoanshi-workspace/z14`。脚本使用临时索引，依赖本仓库历史和同目录的 delta.zip、eol.json。采访工具由后续 Git 提供。

| 本地版本 | 范围 |
|---|---|
| d7064f0 | 本地 OCR 与验证脚本 |
| 32c572a | 后端、数据库迁移、研发 1.5 之前及本节点的修复 |
| 75a698f | 患者端、家庭协同和提醒 |
| 8f4ed9e | 药师端、Android 及 CI |
| 92c8252 | 正式文档、竞赛与验收记录 |
| 2377265 | 采访启动与停止入口 |

提交前源树执行后端 `mvn -o verify` 239 项通过，患者端 `npm.cmd run test:unit:ci` 22 项通过，三端各执行 `npm.cmd run build` 成功。构建有分包大小提示。保留原有控制器和两份历史报告的末尾空行、药师 Android 构建文件行尾空格。未在每个中间提交独立重建。CLAUDE.md 删除未提交。

## 模拟验收

使用 JDK 21、Node 22、本机 RapidOCR、MySQL 18306 的独立库 yaoanshi_interview（V17）、Redis 14 和 MinIO 桶 yaoanshi-interview。原验证库仍为 V15。患者 3001、医生 3002、药师 3003、后端 8080、OCR 19090。普通模式和采访模式不并行。

使用 Playwright 驱动三个独立 Chromium 会话，通过表单登录和首次绑定，无预置会话。按[脚本](D:/yaoanshi-workspace/i14/two.mjs)操作，页面之间部分使用直接路由。第一轮试跑因药师登录实际落到 dashboard 而非 workorders 超时，修正脚本后通过。复跑使用本版患者端 scripts 目录，设置 ROUND 为新四位模拟编号，在进程环境中提供 otp、doctor、pharmacist 测试值，通过 `Get-Content D:/yaoanshi-workspace/i14/two.mjs -Raw -Encoding UTF8 | node --input-type=module -` 运行。脚本会写入模拟记录，限采访环境且当日 20 点前运行。

| 记录 | 处方 | 计划与打卡 | 咨询 |
|---|---|---|---|
| [第一轮](D:/yaoanshi-workspace/i14/round1403.log) | 2，识别两项并复核 | 2 生效，任务 31 已服药 | 3 升级、医生回复、关闭，患者回读 |
| [第二轮](D:/yaoanshi-workspace/i14/round1404.log) | 3，识别两项并复核 | 3 生效，任务 61 已服药 | 5 同流程通过 |

两轮均在患者表单中自报，筛查响应成功，药师保存草稿并启用，自报记录转入。使用虚构药名，未验证特定风险命中。医生空队列可见。重复启动被拦截。运行中仅停止 OCR 后，[处方 4 仍登记并可进入人工复核](D:/yaoanshi-workspace/i14/round1499.log)，未完成该份人工复核提交。

停止应用及三个容器后从双击入口重启，[旧患者重新登录](D:/yaoanshi-workspace/i14/relogin1403.log)仍显示已服药。[重启前](D:/yaoanshi-workspace/i14/before.tsv)与[重启后](D:/yaoanshi-workspace/i14/after.tsv)摘要一致。前两行依次为处方编号及状态、计划编号及状态、任务编号及状态、打卡结果及有效位、咨询编号及状态，末两行是自报编号、状态及转入项。1415、1416 仅完成绑定，备作现场使用。结束时停止应用和本次启动的容器，保留验证数据。

未执行操作系统重启、手机实测、并发工单、离线冲突或临床验收。未推送、合并或部署。
