# 研发 1.4 · 自报转入与启用事务

2026-12-13，`codex/sec-005-ai-data-boundary` @ `ead0620ec3527d51908365b44f6c7adc6a969590` 加当前未提交增量。[文件清单](D:/yaoanshi-workspace/1.4/files.md) · [输入摘要](D:/yaoanshi-workspace/1.4/inputs.json) · [修复前 E08](stage-1.2.md)。

**结论**　两套独立 MySQL V17 模拟库各通过 24 组转移、14 组自报筛查和 1 条家庭协同流程。[首轮](D:/yaoanshi-workspace/1.4/final1) 与 [第二轮](D:/yaoanshi-workspace/1.4/final2) 的 38 组状态、药品剂量、任务汇总、审计事件、背景探针和筛查字段比对无差异。两轮 D03 均为撤回成功、启用失败，未观测到相反顺序。两轮只读核对均为 0 项，此结果仅涉及新建模拟库。

[筛查首轮](D:/yaoanshi-workspace/1.4/final1-screen) · [筛查第二轮](D:/yaoanshi-workspace/1.4/final2-screen) · [家庭协同首轮](D:/yaoanshi-workspace/1.4/final1-family-resume.log) · [家庭协同第二轮](D:/yaoanshi-workspace/1.4/final2-family-resume.log) · [证据摘要](D:/yaoanshi-workspace/1.4/hashes.json)

## 修复与边界

- 保存新版本只写候选来源。药师选择同名行或新增，改名、删除、解除关联均清除候选。已生效计划再编辑不继承已转入来源。
- 启用时依次锁定患者、计划、工单和自报，校验权限、筛查、来源和剂量确认内容。复筛仅按 ID 排除计划内的有效自报。任务、转移和审计与启用共同提交。旧回写只确认已经完成的精确关联。
- V17 只增加可空来源和版本内唯一约束。历史异常由[只读 SQL](../ops/sql/review-self-report-transfers.sql)列出待核编号，未连接业务库、未推断历史来源。回退时保留来源列，暂停转入与旧回写入口，核对候选和终态后再恢复。
- 双 ACTIVE、旧任务与同版重启留在研发 1.5。仅验证模拟数据和本机浏览器，不代表真实医院数据、临床效果、设备通知或生产负载。未提交、集成或部署。

## 核对依据

| 用例 | 检查内容 | 记录 |
|---|---|---|
| B01、B02 | 保存及新会话仍为草稿，原自报待审，来源保留 | [重登](D:/yaoanshi-workspace/1.4/final1/B02.json) |
| B03、B03F/C/R | 有效背景探针由修复前 1→0→1 或 1→0→0 变为 1→1→1。只有成功时自报变成已转入 | [草稿](D:/yaoanshi-workspace/1.4/final1/B03-draft.png) · [成功](D:/yaoanshi-workspace/1.4/final1/B03.json) · [40036](D:/yaoanshi-workspace/1.4/final1/B03R.json) |
| B04–B07 | 待审背景在超时、取消和复筛失败时保持 0→0→0，成功为 0→0→1 | [失败](D:/yaoanshi-workspace/1.4/final1/B06.json) · [成功](D:/yaoanshi-workspace/1.4/final1/B07.json) |
| B08–B12 | 删除后不转、移位不串行、同名选择第二行。拒绝同患者错项和跨患者回写，合法重试无新事件 | [同名行](D:/yaoanshi-workspace/1.4/final1/B10-form.png) · [幂等](D:/yaoanshi-workspace/1.4/final1/B12.json) |
| D01、D07 | 拒绝未确认、重复、错误目标和新旧剂量不符。页面取消不写入，重新确认可启用 | [接口](D:/yaoanshi-workspace/1.4/final1/D01.json) · [页面](D:/yaoanshi-workspace/1.4/final1/D07.json) · [剂量弹窗](D:/yaoanshi-workspace/1.4/final2/D07-dose.png) |
| D02、D03、D06 | 两个草稿竞争同一来源、患者撤回与启用并发，每次只成功一方。已停用来源不能转入 | [竞争](D:/yaoanshi-workspace/1.4/final1/D02.json) · [撤回](D:/yaoanshi-workspace/1.4/final1/D03.json) |
| D04、D05 | 隔离库临时 CHECK 约束分别拒绝第二条工单审计和任务插入。失败后对比计划、来源、任务汇总及事件，去掉约束重试成功 | [双来源回滚](D:/yaoanshi-workspace/1.4/final1/D04.json) · [任务失败](D:/yaoanshi-workspace/1.4/final1/D05.json) |
| D08、D09 | 拒绝带来源直接启用、同版重复、药名不符。页面改名再保存并启用，原自报仍待审 | [拒绝](D:/yaoanshi-workspace/1.4/final1/D08.json) · [改名](D:/yaoanshi-workspace/1.4/final1/D09.json) |

## 测试记录与限制

两轮使用同一业务包。首轮 D09 初次缺少必填时间，补齐后从 D09 继续。第二轮 D07 增加弹窗文字断言，等待动画结束时遇到浏览器取消动画，改等实际可见后从 D07 继续。两次都换用新模拟患者，失败尝试未计入用例。[测试脚本摘要](D:/yaoanshi-workspace/1.4/test-versions.txt)记录差异。初测中 MySQL 不允许创建触发器，正式试验采用临时 CHECK 约束，未提高权限。

## 复核与复跑

Java 21、Maven 3.9.10、Node 22、Playwright Chromium、MySQL 8、Redis 和 MinIO。后端 `mvn -o package` 通过 [233 项](D:/yaoanshi-workspace/1.4/final-tests.txt)，药师端 `npm.cmd run build` 通过，Vite 有大包提示。OCR 测试固定占用 19090，与隔离服务串行运行。

在 PowerShell 进入 `D:/yaoanshi-workspace/1.4`，运行 `python verify.py` 核对摘要，`python compare.py` 只读比较原结果。摘要依赖同版工作树、构建包及 1.3 的隔离启动脚本和模型，文件变化时停止同版复跑。前端依赖使用目录联接，禁止在联接上安装或递归清理。

实际复跑使用全新、未占用的标识，例如在一个终端执行 `python -u run.py replay01`，就绪后另一个终端执行 `.\suites.ps1 replay01`。脚本只用于该临时栈，包含临时规则表故障与约束注入。成功自动停止，中断后在同一目录创建对应的 `replay01.stop`，等待启动器退出。不要复用历史标识或将脚本指向现有业务环境。

## 留存

`python verify.py` 核对 529 项输入及 281 项复核文件，[只读比对](D:/yaoanshi-workspace/1.4/compare.py)覆盖两轮 38 组。服务、容器和端口已回收。自动审批阻止批量清理，辅助目录下的 smoke、round1、screen1 三个试跑目录合计约 10.9 MiB，另有临时日志和重复截图。它们未列入正式证据摘要。复跑启动器加设版本校验及新编号检查，增加检查后仅做静态检查和独立摘要核验。
