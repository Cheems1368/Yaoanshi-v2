# 研发 1.5 · 计划换版与同版重复启用复验

2026-12-13，`codex/sec-005-ai-data-boundary` @ `ead0620ec3527d51908365b44f6c7adc6a969590` 加本地增量。沿用 [1.4 同版输入](D:/yaoanshi-workspace/1.4/inputs.json)。本文的“重启”指再次启用同一份计划。仅复验，未改业务代码、迁移或历史数据。

**换版后旧计划和任务仍在，普通计划重复启用后历史打卡从列表消失。** 原始打卡行仍有效。带自报来源的版本在本次重试中保持不变。以下结果限本机模拟，不能推断真实患者受影响人数或设备重复响铃。

## 复验结果

两套全新 MySQL V17 各运行 14 组。A02、B01、B04 重复同一换版路径，C01–C03 重复同一历史打卡路径，分别核对不同指标。[第一轮](D:/yaoanshi-workspace/1.5/first) · [第二轮](D:/yaoanshi-workspace/1.5/second) · [只读比对](D:/yaoanshi-workspace/1.5/compare.py) · [摘要](D:/yaoanshi-workspace/1.5/hashes.json)

| 病例 | 实测 | 判定 |
|---|---|---|
| A01、A04 | 首次启用 1 份 ACTIVE、30 条任务。第二名患者启用后首位患者快照不变 | 本样本符合预期 |
| [A02](D:/yaoanshi-workspace/1.5/first/A02.json)、[A03](D:/yaoanshi-workspace/1.5/first/A03.json) | 复跑 [E08 C01](stage-1.2.md)，两份 ACTIVE 各 30 条未删除任务，无 REPLACED 事件。连续换版三次后 4 份 ACTIVE、120 条未删除任务 | 违反单一生效计划约定 |
| B01、B02、[B03](D:/yaoanshi-workspace/1.5/first/B03.json) | 旧任务全部保留，历史打卡仍可查。晚间换版后，旧版当日 09:00 已完成、23:59 待服，新版又生成切换前 09:00 待服。首轮任务分别为 393、394、451 | 未按切换时刻处理未来任务，另见新版补建过去时点 |
| [B04 接口](D:/yaoanshi-workspace/1.5/first/B04.json) · [患者页](D:/yaoanshi-workspace/1.5/first/B04.png) | 今日任务接口返回新旧两条。当前计划与七天提醒窗口只取新版，页面仅显示模拟药 C。旧药筛查探针由 1 条变为 0 条 | 多个读取入口不一致。未观测到页面双卡 |
| [C01](D:/yaoanshi-workspace/1.5/first/C01.json)、C02、[C03](D:/yaoanshi-workspace/1.5/second/C03.json) | 昨日生效，昨日和今日各完成一次。再启两次，任务总行数 30→60→90，未删除始终 30。两条完成任务被软删除，原打卡仍有效且未删除。列表 2→0→0，昨日至今日 CSV 完成率 100%→0%→0%。提醒窗口今日任务换 ID，状态从完成变为待服 | 同版重复启用有副作用，存在重复提醒风险 |
| [C04](D:/yaoanshi-workspace/1.5/first/C04.json) | 带已确认自报来源，启用后重试两次，任务、来源、事件无变化 | [E10](stage-1.4.md) 保护路径有效，本例未预置打卡 |
| [D01](D:/yaoanshi-workspace/1.5/first/D01.json) | 用临时 CHECK 拒绝新计划任务插入，返回业务码 500，原计划、草稿、任务、打卡和事件快照不变 | 本次失败回滚符合预期 |
| [D02 首轮](D:/yaoanshi-workspace/1.5/first/D02.json) · [第二轮](D:/yaoanshi-workspace/1.5/second/D02.json) | 同患者两份无来源草稿并发启用，两请求均返回 200，最终双 ACTIVE、60 条未删除任务 | 不满足单一 ACTIVE。串行也能复现，无法据此认定锁失效 |

## 原因与修复建议

依据 [后端契约](<../Standard document/BACKEND_STRUCTURE.md>) 的计划及任务规则。以下建议尚未实施。

1. **换版。** AdminMedicationPlanService.activateInternal 先把目标设为 ACTIVE，MedicationPlanMapper.replaceOtherActivePlans 将同一状态写给旧行。任务清理使用新计划 ID。建议在患者锁和现有事务内识别旧版本，明确写入 REPLACED 并记录替换事件。按实际切换时刻处理旧版未来未触发任务，保留过去与已完成任务，新版生成不能补出切换前待服项。补测跨日、切换时点相等、已触发未完成和延迟生效。
2. **重复启用。** activatePlan 仅对带来源的 ACTIVE 版本直接返回。普通版本从生效日软删除再生成，未排除完成任务。建议在权限和归属核验后，对内容未变的当前生效版本统一幂等返回，断言任务 ID、打卡、导出、事件不变。另测旧版本重启，避免把历史双 ACTIVE 误当作当前版本。
3. **读取与历史排查。** 今日接口按患者和日期查未删除任务，患者页使用提醒窗口。打卡列表内连接未删除任务，导出按可见任务计算。先只读列出多 ACTIVE、旧版未来待办、有效打卡关联已删除任务及同期重建项，按事件和实际切换时间人工核对。不能仅凭最新 ID 批量停用或恢复。上线前另验家属通知、设备调度及历史修复。

## 复核与复跑

两轮 14 组归一化结果一致，D02 的 ACTIVATED 事件均按 24→25 写入，未覆盖反向顺序。38 项摘要核验通过。两轮 [B04 页面截图](D:/yaoanshi-workspace/1.5/second/B04.png) 保留各自的逾期时间。临时容器、网络和端口均已释放。自动审批拦截批量清理，辅助目录 1.5 下的 trial、四份 .out 日志及 .ready、.stop 标记未删除，均未纳入正式摘要。

Java 21.0.12、Node 22.22.3、Playwright Chromium、MySQL 8、Redis、MinIO、本机 OCR。复用 1.4 业务包和前端，未重新构建。两轮串行，各自独立容器和网络。仅 B04 检查浏览器页面，其余用 API 与数据库。任务时间按北京时间解释，数据库时间为 UTC。昨日打卡由接口补录。试跑不计入正式轮次。

在 PowerShell 进入 `D:/yaoanshi-workspace/1.5`。只读执行 `python compare.py` 核对摘要和已保存的两轮反例。脚本按计划相对序号、任务状态、有效关联、筛查及导出等比较，同轮单独检查原始 ID。比对通过表示反例稳定复现。B04 初步假设页面也有两卡，首轮实测并核查 MedicationTabPage 后改为断言仅显示新版。

实际复跑依赖 [1.4 环境](stage-1.4.md)，先核对 `python ../1.4/verify.py`。选择北京时间 09:00 之后、23:59 之前且留足两轮时间，使用全新编号运行 `python -u replay.py rerun1 rerun2`，再执行 `python compare.py rerun1 rerun2`。仅限隔离栈，禁止指向业务库。启动器检查端口，结束自动停止，异常中断时在本目录创建对应编号的 .stop 文件并等待退出。不要重复使用历史编号。当前树或依赖变化时保留旧版证据，用独立目录另验修复版。
