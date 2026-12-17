# 研发 1.8 紧急求助与服务边界

2026-12-16，`D:/yaoanshi`，分支 `codex/sec-005-ai-data-boundary`，基线 `726b998e4a66530c39e0e3f3c76665d4a39e75b0` 加未提交的 1.7 和 1.8 工作区差异。验证使用团队模拟数据。

## 变更与结果

- 修复前定向 24 项中有 4 项按预期失败。药师可认领急症、患者可继续回复、认领误计首响，普通创建请求还能传入优先级和服务说明。手机尺寸的 Chromium 反例确认勾选后没有立即出现拨打 120 的引导。[修复前定向日志](D:/yaoanshi-workspace/wo18/before-tests.log) · [勾选截图](D:/yaoanshi-workspace/wo18/before-checkbox.png)
- 患者和家属勾选后立即看到线下急救指引，可自愿提交留档。服务端按 `requiresOfflineEmergency` 分流，保留对高风险自报用药的独立审核。紧急留档开放只读详情和附件播放。授权药师确认后归档，记录工单复用 `CLOSED`，事件保留提醒内容、操作者和时间。通知在业务提交后发送，归档不触发问卷。拨打 120 的指引依据国家卫生健康委员会《中国公民健康素养》解读第 58 条。[国家卫健委原文](https://www.nhc.gov.cn/xcs/c100123/202404/c30d31cb877749ce94ce23d2c55ad973/files/1733220375762_77083.pdf#page=48)
- 普通工单在非服务时间仍创建和通知。北京时间周一至周五 08:30（含）至 17:30（不含），药师从提交累计 2 个服务小时，医生从升级累计 4 个服务小时。首响由对应岗位首次实际回复、明确处理结论或升级记录。V18 记录各岗位截止与实际时间，服务说明、处理意见、驳回原因各有字段。历史单独标为 `URGENT` 的记录保留优先级，历史截止为空，仅用可核的专业事件补录实际首响及结论。
- 两套 MySQL 8.0.42 都先迁移到 V17，写入模拟历史样本后再运行 V18。最终两轮各通过 7 项隔离用例，覆盖历史迁移、角色和急症入口拦截、旧升级工单归档、同一药师并发重试、两名药师竞争、归档和普通回复竞争、事务回滚、普通首响及通知终态。定向 49 项通过，其中 14 项覆盖固定时间的开闭边界、跨日和跨周末。[隔离 A 定向](D:/yaoanshi-workspace/wo18/mysql-a-final.log) · [A 终态](D:/yaoanshi-workspace/wo18/rows-a.tsv) · [B 终态](D:/yaoanshi-workspace/wo18/rows-b.tsv)
- 后端 `mvn -o verify` 通过 274 项及 JaCoCo 门槛，跳过 0 项。包含另在临时 MySQL 上复跑的 1.7 全部 8 项。此前只启用 1.8 的全量运行，预期跳过该 1.7 测试类的 8 项。患者端单测 26 项、lint 和三端 Web 构建通过。构建保留既有大包体提示。[最终全量](D:/yaoanshi-workspace/wo18/verify-all.log) · [患者单测](D:/yaoanshi-workspace/wo18/patient-unit.log)
- Chromium 两轮各检查 5 个入口。患者用手机尺寸提交文字，家属用桌面尺寸录制并提交语音，均验证服务时段自动刷新、断网时的指引、上传中和失败时的提示，以及成功后的只读详情。药师桌面和移动端验证先取消再确认，只有确认发送归档请求。医生桌面和移动端验证紧急记录无普通操作入口。普通时限采用北京时间显示，并在不同浏览器时区验算。[两轮结构化结果](D:/yaoanshi-workspace/wo18/browser.log) · [患者勾选](D:/yaoanshi-workspace/wo18/patient-guidance.png) · [药师确认](D:/yaoanshi-workspace/wo18/pharmacist-confirm.png) · [医生只读](D:/yaoanshi-workspace/wo18/doctor-read-only.png)

## 复跑与适用范围

- 用独立 MySQL 数据目录和仅绑定回环的实例。1.8 两轮端口为 `24631`、`24636`，各创建空库 `workorder18`。在 `backend-v2` 分别设置 `$env:WORK_ORDER_18_MYSQL_PORT='24631'` 或 `'24636'`，执行 `mvn -o "-Dtest=HelpOrderBoundaryMySqlTest,HelpOrderServicePolicyTest,AdminHelpOrderServiceTest,AppHelpOrderServiceTest,HelpOrderVoiceTranscriptionServiceTest" test`。迁移测试会自动准备 V17 样本。联合运行需另启端口 `24621` 的空库 `workorder17`，设置 `$env:WORK_ORDER_MYSQL_TEST='true'` 后执行 `mvn -o verify`。
- 在三端项目目录执行 `npm.cmd run build`。运行 `npm.cmd run preview -- --host 127.0.0.1 --port <端口> --strictPort`，患者、药师、医生分别使用 24632、24633、24634，再执行 `node D:/yaoanshi-workspace/wo18/browser.mjs`。修复前截图对应 1.7 工作区的患者构建，不能直接用当前构建复跑。[Chromium 脚本](D:/yaoanshi-workspace/wo18/browser.mjs) · [反例脚本](D:/yaoanshi-workspace/wo18/browser-before.mjs)
- 数据库测试使用实际 MySQL、Flyway、Mapper 和 Spring 事务，身份和推送网关使用替身。浏览器以模拟 HTTP 和文件存储运行，音频源为 Chromium 模拟麦克风。真实院方流程、用户理解度、原生设备、真实推送通道、演示或生产数据库和生产负载均未验证。工作时段固定按周一至周五，当前契约未纳入节假日调休。以上结果为工作区分支验证，未提交、集成或部署。
- 三套临时 MySQL 与三端预览已停止，六个端口已释放。自动审批以策略阻止删除临时数据目录及同批运行日志，三个已停止的测试库数据目录共约 585 MB，仍在 `wo18`。复跑时可先将原目录用于历史留存，再为新运行准备空数据目录。留存证据的 21 项文件哈希可只读核对。[SHA-256 清单](D:/yaoanshi-workspace/wo18/SHA256SUMS.txt)
