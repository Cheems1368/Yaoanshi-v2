# 研发 1.5 P0 · 计划换版与同版重复启用修复

2026-12-13，D:/yaoanshi，`codex/sec-005-ai-data-boundary` @ `ead0620ec3527d51908365b44f6c7adc6a969590` 加工作树增量。对照 [E11 修复前反例](stage-1.5.md)。[同版输入](D:/yaoanshi-workspace/1.5-fix/inputs.json) · [证据摘要](D:/yaoanshi-workspace/1.5-fix/hashes.json) · [只读比对](D:/yaoanshi-workspace/1.5-fix/compare.py)

**结论**　两套独立 MySQL V17 模拟库验证通过。换版只保留一份 ACTIVE，撤销旧版未触发的未来待办。普通版本连续启用两次，任务 ID、有效打卡、审计和完成率不变。历史多份 ACTIVE 阻断启用，未自动处理存量。未提交、合并或部署。

## 修复与影响

- 服务端在患者锁内核对当前生效 ID。药师预筛查返回 `expectedActivePlanId`，草稿启用和直接提交 ACTIVE 均核对。旧客户端不传该字段仅能在无生效计划时首次启用，重复请求唯一 ACTIVE 可幂等返回。换版需先升级调用方。冲突返回业务码 409，重新获取版本并复核。该字段不能证明药师已确认风险。
- 首建按填写时间生成，可补历史。换版以服务端 UTC 秒级时间为界，旧计划标记 REPLACED，结束时间不晚于切换时刻，新版从切换时刻开始。初次最多生成 30 个北京时间自然日，七天补全沿用有效区间。已保存的未来草稿到时手动启用，直接写 ACTIVE 失败整体回滚。
- 旧版只软删除切换时刻及以后、任务与通知均为 PENDING、没有有效打卡及指针的任务。历史与已触发任务保留。B02 旧版当日 09:00 已到点未记录，今日查询保留这条记录，提醒窗口仅返回新计划。未改变旧任务补打、家属逾期策略或统计分母定义。
- 无迁移。单一生效依赖统一服务入口和患者行锁，直接改库不受该保护。部署前先用[只读异常 SQL](../ops/sql/review-medication-plan-activation.sql)按患者核对。回退时先暂停计划写入，保留成功切换的版本、任务和事件，禁止恢复旧逻辑后直接开放重启。

## 两轮结果

[首轮病例](D:/yaoanshi-workspace/1.5-fix/first) · [第二轮病例](D:/yaoanshi-workspace/1.5-fix/second) · [边界首轮](D:/yaoanshi-workspace/1.5-fix/first-edge) · [边界第二轮](D:/yaoanshi-workspace/1.5-fix/second-edge)

| 场景 | 验收结果 |
|---|---|
| A01–A04 | 首建、跨患者隔离正常。[连续三次换版](D:/yaoanshi-workspace/1.5-fix/first/A03.json) 后 1 ACTIVE、3 REPLACED。120 条物理行中 90 条已软删除，30 条有效。每次均有替换事件。 |
| B01–B04 | [当日部分完成](D:/yaoanshi-workspace/1.5-fix/second/B03.json) 保留昨日和今日打卡，撤销旧 23:59，未补新 09:00。[页面](D:/yaoanshi-workspace/1.5-fix/first/B04.png) 只显示新待办，旧药探针 1→0。 |
| 时点对照 | 主矩阵将普通时点设为 23:59，确保当天还有未来待办。另跑 [E11 原 09:00 场景](D:/yaoanshi-workspace/1.5-fix/first-exact/C01.json)，晚间首建不补当天过去剂次，旧版 29 条均失效，新版 29 条从次日开始。 |
| C01–C04 | [普通计划](D:/yaoanshi-workspace/1.5-fix/first/C01.json) 任务 30→30→30，打卡 2→2→2，两日导出 100%→100%→100%。[带自报来源](D:/yaoanshi-workspace/1.5-fix/second/C04.json) 无重复转入。 |
| D01、E04 | 分别用 CHECK 拒绝新版任务和旧版替换事件，失败前后计划、任务、打卡和事件快照一致。 |
| D02、E03 | 不同草稿竞争，[首轮](D:/yaoanshi-workspace/1.5-fix/first/D02.json) 200/409，[第二轮](D:/yaoanshi-workspace/1.5-fix/second/D02.json) 409/200。相同草稿并发均成功，只有一次启用事件。 |
| E01、E02、E05、E06 | 未来草稿提前阻断、到时手动成功，过期、已停止、多 ACTIVE 和过期预期版本被拒。保留已触发任务，直接 PUT 经复核可换版。 |
| 只读异常 | E02 注入双 ACTIVE，核查命中后恢复模拟状态。[首轮](D:/yaoanshi-workspace/1.5-fix/first-review.txt) 与 [第二轮](D:/yaoanshi-workspace/1.5-fix/second-review.txt) 各两行，均对应 E05 人工标为 SENT 的同一未来任务，分别命中旧待办和区间外任务。两轮自报转入专项核查均为零。 |

第二轮追加 [T01 跨日](D:/yaoanshi-workspace/1.5-fix/second-extra/T01.json)，昨日 23:59 至明日 00:00 共六个时点，首尾均包含。随后注入已删除任务关联有效打卡和同一时点重建，两个检查均命中。[T02 药师页面](D:/yaoanshi-workspace/1.5-fix/second-extra/T02.json) 在筛查后插入一次竞争启用，验证冲突提示、重新筛查、成功后禁用当前版本按钮、未来草稿和历史异常提示。[仓库 C01](D:/yaoanshi-workspace/1.5-fix/second-regression/C01.json) 另验旧请求重试。另用 [固定时钟单测](../backend-v2/src/test/java/com/medicine/service/admin/MedicationPlanCutoverTest.java) 在北京时间零点切换，核对旧任务清理参数与新任务时点一致，00:00 纳入，00:01 超过结束时间被排除。该秒级边界使用模拟 Mapper，未在真实数据库冻结时钟。

## 验证与复跑

Java 21、Node 22、Chromium、MySQL 8、Redis、MinIO、本地 OCR。后端 `mvn -o "-Dtest=AdminMedicationPlanServiceTest" test` 15 项通过，`mvn -o verify` 238 项通过且覆盖率达标。补入固定时钟单测后，原业务包未变，最终 `mvn -o test` 239 项全通过。[补测摘要](D:/yaoanshi-workspace/1.5-fix/boundary-hashes.json) 单列，不改两轮原清单。药师端 `npm.cmd run build` 通过，有大包提示。两轮各运行核心 14 组、边界 6 组、09:00 对照、药师 DDI 21 组、自报筛查 14 组、转入 24 组、家庭协同 1 条。自报撤回竞争两轮均为撤回成功。只代表模拟数据和本机浏览器，未测真实业务库、设备响铃、生产并发负载及临床效果。

在 PowerShell 进入 `D:/yaoanshi-workspace/1.5-fix`，执行 `python verify.py` 和 `python compare.py`。前者按旧清单核对 529 项输入和修复版 719 项输入，后者核对 165 项摘要及归一化断言。before 仅留存被覆盖的原文件和旧 jar，配合未变文件核对旧版。旧启动器直接核对当前树会拒绝漂移，禁止改写原清单。两轮使用的原自报脚本由 repo 快照提供，最终仓库 C01 单独校验。前端 node_modules 为联接，禁止沿联接清理。

实际复跑需同版环境、空闲端口和未使用编号，避开北京时间 09:00 前及跨午夜。一个终端运行 `python -u run.py replay1`，就绪后另一终端在同目录执行下列步骤。仅限专用模拟栈，包含临时约束、规则表故障和异常样本。结束后等待启动器退出，再换 replay2 串行复跑。执行 `python compare.py replay1 replay2` 比较两轮。第二轮附加检查须在 review.py 之后、停止之前运行 `pwsh -NoProfile -File extra.ps1 replay2` 和 `pwsh -NoProfile -File suite.ps1 replay2 regression C01`。

```powershell
$r = 'replay1'
try {
  foreach ($s in 'test','edge') {
    pwsh -NoProfile -File "./$s.ps1" $r *> "$r-$s.log"
    if ($LASTEXITCODE) { throw $s }
  }
  foreach ($s in 'family','screen','transfer','ddi') {
    pwsh -NoProfile -File suite.ps1 $r $s *> "$r-$s.log"
    if ($LASTEXITCODE) { throw $s }
  }
  pwsh -NoProfile -File exact.ps1 $r
  if ($LASTEXITCODE) { throw 'exact' }
  python review.py $r
  if ($LASTEXITCODE) { throw 'review' }
  if ($r -eq 'replay2') {
    pwsh -NoProfile -File extra.ps1 $r
    if ($LASTEXITCODE) { throw 'extra' }
    pwsh -NoProfile -File suite.ps1 $r regression C01
    if ($LASTEXITCODE) { throw 'regression' }
  }
} finally { New-Item -ItemType File "$r.stop" }
```

首次定向断言误拦审计读取，改为只允许详情查询。首次启动缺账号脚本，补入后重建。T01/T02 试跑路径拼接错误，修正后换患者重跑。最终复跑入口改为显式读取同哈希脚本，已做静态及摘要检查，未再跑第三套库。两套临时栈、端口、日志与标记已回收，保留结构化病例、构建结果及关键截图。
