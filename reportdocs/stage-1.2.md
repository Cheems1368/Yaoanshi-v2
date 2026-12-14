# E08 · 阶段 1.2 自报用药复现记录

[全部报告](README.md) · [本阶段实验目录](D:/yaoanshi-workspace/1.2/) · [离线环境恢复](D:/yaoanshi-workspace/README.md)

2026-12-12，D:/yaoanshi，codex/sec-005-ai-data-boundary @ ead0620ec3527d51908365b44f6c7adc6a969590 加阶段 0 和 1.1 本地增量。两个独立临时库各运行 24 个核心病例、3 个有效自报连续性变体和 1 个双有效计划对照。两轮 28 组结果一致。复现完成，业务缺陷尚未修复。

## 证据怎么读

- 阶段 0 的 4,784 个文件和 3 个模型先恢复校验，叠加 [阶段 1.1 增量](D:/yaoanshi-workspace/1.1/phase11.zip) 后比对 4,785 个文件。隔离副本离线打包并安装依赖。使用 MySQL V15、独立 Redis 和 MinIO、Playwright Chromium 与两个 Web 入口。数据均为模拟输入，不能推断临床效力或真实发生率。
- A、B 对应项目内置规则 DDI-HIGH-ASPIRIN-WARFARIN-CN 的两个药名。仅用该规则命中作为软件探针，C、D 为模拟名称。剂量是占位文字。测试使用现有种子规则集，未清空其他规则。
- [首轮原始记录](D:/yaoanshi-workspace/1.2/evidence) 分批执行，[复跑记录](D:/yaoanshi-workspace/1.2/replay) 在全新库串行执行。表内编号可打开复跑 JSON。每例记录输入、请求响应、队列排名与紧急标签、详情风险和数据库阶段快照。截图只含团队模拟账号。A11、A12 是直调对照，未模拟患者点击告警。A09 是单个筛查请求超时；A10、B06、B03R 在临时库短时改名规则表，随后还原。A10 故障中直接读取详情，恢复后再看队列及详情。
- [比对脚本](D:/yaoanshi-workspace/1.2/compare.py) 按编号比对两轮，保留状态、药品及剂量、风险、转移关联、任务汇总和事件类型。排除自增 ID、具体时刻和队列其他患者的变化。第二轮补记预填 GET 和计划保存 POST/PUT。首轮试跑中，空服药时间被表单拒绝，重新登录也曾使旧会话无法读队列。两次均未计为成例，后续补齐必填字段，将重登录排在最后。
- 每轮原始产出 28 份 JSON 和 106 张截图。现保留两轮 56 份 JSON 和下文引用的 10 张截图，参见 [校验清单](D:/yaoanshi-workspace/1.2/hashes.json)。原始数据中的 calls 顺序为路径、HTTP 状态或网络错误、业务码或请求方法。states.rows 按首列区分。report 记录自报 ID、药品、剂量、状态、工单 ID、目标项 ID。order 记录工单 ID、类别、优先级、状态和关闭时间。reply 记录事件 ID、工单 ID、事件类型和目标状态。plan 记录计划 ID、版本、状态和确认时间。item 记录项 ID、计划 ID、药品、剂量和序号。tasks 按计划、状态和删除标记计数。event 记录计划事件 ID、计划 ID 和事件类型。probe 是用 B 调用患者筛查接口的结果。

## A 组 · 提交与药师复核

每次新工单都是 SUBMITTED，自报记录为 PENDING。初始优先级和页面紧急标签一致。每例新工单均排在当次队列首位，打开详情后工单优先级未变。A06 普通工单排在早先紧急工单之前，符合当前创建时间及 ID 倒序查询。没有发现按紧急程度置顶的证据。

| 病例 | 操作 | 患者筛查 | 初始工单 | 详情高风险数 | 判定 |
|---|---|---|---|---|---|
| [A01](D:/yaoanshi-workspace/1.2/replay/A01.json) | 无背景单药 A | 0 | NORMAL | 0 | 此输入排除误报 |
| [A02](D:/yaoanshi-workspace/1.2/replay/A02.json) | A+B | 0 | NORMAL | 1 | 同批漏筛 |
| [A03](D:/yaoanshi-workspace/1.2/replay/A03.json) | B+A | 0 | NORMAL | 1 | 反序仍漏筛 |
| [A04](D:/yaoanshi-workspace/1.2/replay/A04.json) | 有效计划 A 后报 B | 1 | URGENT | 1 | 有效计划对照成立 |
| [A05](D:/yaoanshi-workspace/1.2/replay/A05.json) | 有效自报 A 后报 B | 1 | URGENT | 1 | 有效自报对照成立 |
| [A06](D:/yaoanshi-workspace/1.2/replay/A06.json) | 待审 A 后报 B | 0 | NORMAL | 1 | 入口范围不同，是否纳入待审背景待决策 |
| [A07](D:/yaoanshi-workspace/1.2/replay/A07.json) | A+B+C | 0 | NORMAL | 1 | 加入无关项仍漏筛 |
| [A08](D:/yaoanshi-workspace/1.2/replay/A08.json) | A+A+B | 0 | NORMAL | 1 | 写入三条，详情仅一对，患者端去重效果证据不足 |
| [A09](D:/yaoanshi-workspace/1.2/replay/A09.json) | 有效自报 A，报 B 时筛查超时 | 超时 | NORMAL | 1 | 提交成功，无独立待核标记 |
| [A10](D:/yaoanshi-workspace/1.2/replay/A10.json) | 同上，规则表不可读 | HTTP 500 | NORMAL | 故障中 500，恢复后 1 | 详情补算也会失败 |
| [A11](D:/yaoanshi-workspace/1.2/replay/A11.json) | 命中后直传 NORMAL | 1 | NORMAL | 1 | 服务端未纠正低报 |
| [A12](D:/yaoanshi-workspace/1.2/replay/A12.json) | 单药 C 直传 URGENT | 0 | URGENT | 0 | 服务端未纠正高报 |

关键画面见 [A02 患者](D:/yaoanshi-workspace/1.2/replay/A02-patient.png)、[A02 队列](D:/yaoanshi-workspace/1.2/replay/A02-queue.png)、[A02 详情](D:/yaoanshi-workspace/1.2/replay/A02-detail.png)、[A04 告警](D:/yaoanshi-workspace/1.2/replay/A04-alert.png)、[A10 提交后](D:/yaoanshi-workspace/1.2/replay/A10-patient.png)。筛查失败仍可事实登记符合现行流程，缺陷在于缺失明确的筛查未完成状态和可靠的复核入口。截图仅能证明拍摄时的页面状态。

## B 组 · 草稿转移与背景连续性

探针数按转前、草稿、后续操作排列。PENDING 原本不在有效背景中，所以 0→0 本身不能证明背景丢失。ACTIVE 的 4 个病例均通过已有预填链接进入，药师页面已确认记录不显示转入按钮。页面可达范围与服务接口能力应分开记录。

| 病例 | 操作 | 实际结果 |
|---|---|---|
| [B01](D:/yaoanshi-workspace/1.2/replay/B01.json) | 页面转入，只存草稿 | 自报立即 TRANSFERRED，目标 DRAFT，只有 CREATED |
| [B02](D:/yaoanshi-workspace/1.2/replay/B02.json) | 保存后新会话登录 | 草稿与已转状态持续，未生成任务 |
| [B03](D:/yaoanshi-workspace/1.2/replay/B03.json) | 有效 A 经预填链接存草稿、正常启用 | 1→0→1，背景空档已证实 |
| [B03F](D:/yaoanshi-workspace/1.2/replay/B03F.json) | 同上，预检超时 | 1→0→0，草稿未启用 |
| [B03C](D:/yaoanshi-workspace/1.2/replay/B03C.json) | 同上，增加 B 后取消风险确认 | 1→0→0，草稿未启用 |
| [B03R](D:/yaoanshi-workspace/1.2/replay/B03R.json) | 同上，后端复筛失败 | 1→0→0，40036 仅回滚启用 |
| [B04](D:/yaoanshi-workspace/1.2/replay/B04.json) | 待审 A 转草稿后预检超时 | 未启用，仍为 TRANSFERRED |
| [B05](D:/yaoanshi-workspace/1.2/replay/B05.json) | 待审 A 转草稿加入 B，取消 | 弹窗命中一对，取消后仍已转 |
| [B06](D:/yaoanshi-workspace/1.2/replay/B06.json) | 待审 A 转草稿，后端复筛失败 | 预检成功，启用返回 40036，已转状态未恢复 |
| [B07](D:/yaoanshi-workspace/1.2/replay/B07.json) | 待审 A 保存再正常启用 | 0→0→1，目标项正确，生成任务 |
| [B08](D:/yaoanshi-workspace/1.2/replay/B08.json) | 追加 C 并删除 A | 自报 30 指向项 9，实际为 C |
| [B09](D:/yaoanshi-workspace/1.2/replay/B09.json) | C、A、D 删除首行 C | 正确项 11 仍在，自报 31 错指项 12 的 D |
| [B10](D:/yaoanshi-workspace/1.2/replay/B10.json) | 同名不同剂量 | 自报 32 应对项 16，实际关联第一个同名项 15，剂量不一致 |
| [B11](D:/yaoanshi-workspace/1.2/replay/B11.json) | 直接关联同一患者的其他有效药品 | 接口接受，项 17 为 C，未校验药品一致性 |
| [B12](D:/yaoanshi-workspace/1.2/replay/B12.json) | 跨患者、合法、顺序重复三次回写 | 40010、200、400，末次无新增事件。该条件下排除跨患者及重复成功，未测并发 |
| [C01](D:/yaoanshi-workspace/1.2/replay/C01.json) | 用只含 C 的新计划替换含 A 的旧计划 | 计划 19 和 20 均 ACTIVE，各 30 条未删除任务，探针 1→0。筛查只取最新一份，未测历史打卡及实际通知 |

编号引用复跑库。参见 [B03 草稿](D:/yaoanshi-workspace/1.2/replay/B03-draft.png)、[B03 启用](D:/yaoanshi-workspace/1.2/replay/B03-after.png)、[B05 取消前](D:/yaoanshi-workspace/1.2/replay/B05-cancel.png)、[B09 行顺序](D:/yaoanshi-workspace/1.2/replay/B09-form.png)、[B10 同名项](D:/yaoanshi-workspace/1.2/replay/B10-form.png)。B04–B06 使用先保存草稿再启用当前版本的路径，未将两次点击等同于单击保存并启用。

## 下一轮修复建议，尚未实施

1. **P0，同批筛查与工单优先级。** 患者筛查复用现有药对比较，打开同批内部比较并按规则和无序药对去重。服务端接收自报时按当前有效背景重新筛查，保留现有请求参数供旧端兼容，客户端优先级不作为最终依据。保留失败时事实登记，另行记录筛查未完成并在队列显式提示。建议由业务方决定待审用药是否参与提示、待核如何排序，不能把系统异常等同已确认高风险。先评估是否可沿用工单事件存储，若须新增字段，再按目标树最新迁移号设计默认值及历史未知状态。回归 A01–A12 和筛查恢复后重核。
2. **P0，转移与启用一致性。** 前端用稳定来源 ID 绑定计划项，删除时解除，禁止按名称或旧下标静默匹配。草稿只持久化候选来源，保留自报原状态。建议扩展计划项 DTO 和可空来源列，旧草稿不自动猜配。启用前重新校验租户、患者、工单、药品和关联唯一性，复筛时避免同一来源重复计入。启用、转移及审计同一事务提交，失败全部回滚。旧回写入口只允许已生效、明确对应的目标项，重复请求保持幂等。已有错绑记录只出核对清单，不自动修历史。回归 B01–B12、B03 变体、并发及原家庭协同脚本，更新其中把保存草稿即转入视为成功的旧断言。
3. **P0，换版单独处理。** 核对 replaceOtherActivePlans 的目标状态、历史有效区间及未来任务处理。单独验证同版重启、完成任务、打卡追溯及提醒，不能根据 C01 直接批量停用旧计划。

依据为当前分支的本地模拟结果。未修改业务、数据库迁移、正式契约或部署配置。复跑方法见 [环境说明](stage-1.2-replay.md)。

