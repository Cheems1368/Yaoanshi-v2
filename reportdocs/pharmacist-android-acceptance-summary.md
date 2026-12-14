# 药师 Android 工单验收记录

日期：2026-10-28（北京时间）。当前设备：Redmi K20 Pro / Android 11 / MIUI 12.5.6。测试使用隔离数据库和合成患者/药物/规则数据。

药师手机端本轮范围已完成并安装，手机留在已登录工单列表。亲属号仍延期。

## 锁屏与声音

按用户最新要求，将连续锁屏门槛从 30 分钟改为 10 分钟。最终 APK 于北京时间 21:05:40 至 21:15:40 验收，持续 600114 毫秒，21 次采样均锁屏。

|事件|工单|提交至检测通知|结果|
|---|---:|---:|---|
|普通新工单|22|148 ms|通过|
|新药审核|23|135 ms|通过|
|患者追问|20|129 ms|通过|
|医生结论|21|190 ms|通过|
|末段新工单|24|158 ms|通过|

计时包含 API 请求时间，均低于 5 秒。使用者已分别确认微信后台和本次锁屏期间响铃、振动均收到。此前无声由 MIUI 发声权限与系统响铃时振动设置修正；程序遵守系统音量、静音和勿扰。早先中断尝试不计作通过。

## 功能与回归

- 电脑、APK 同账号独立登录/刷新/退出；退出手机清除所有本应用接收通知，电脑仍可刷新。重新登录历史积压静默。
- 当前工单可见时追问静默刷新；其他工单和后台触发系统提醒，通知内容仅含事件类型。实际点击单条通知精确进入工单，汇总通知进入队列。
- 断线期间三条工单恢复后仅汇总一次；再次重连汇总更新时间不变，无逐条重复通知。
- 三队列、认领/文字回复/升级/驳回/关闭、医生回写只读、列表失败重试、提交失败保留草稿通过。
- 正式生效计划、自报待审核/在用药分开展示；当前规则风险卡、展开参考信息、新药确认/必填原因驳回通过；手机不提供转计划或新药升级医生入口。
- 图片应用内预览、语音加载/播放、模拟转写失败后原音可用、真实转写重试成功。320/390/760 像素与实际 APK 无横向溢出。
- 实际回归发现并修复：责任药师字段漏持久化导致医生结束后不可见/不通知；Capacitor 小整数读取为 0 导致可见工单仍通知；风险卡展开状态漏绑定。均已重新验证。

## 构建与交付

- 后端 `mvn -q clean verify -f backend-v2/pom.xml`：206 测试，0 失败/错误/跳过，JaCoCo 行覆盖率 66.18%。
- 药师 Web 构建、Capacitor sync、原生单测（2 项通知策略测试及模板 smoke test）和 debug APK 构建通过。相关改动范围 diff 检查、PowerShell/Node 脚本语法检查通过。CI 已增加药师 APK 门禁，尚未推送或声称远端 CI 通过。
- [最终 APK](D:/yaoanshi/frontend/pharmacist/android/app/build/outputs/apk/debug/app-debug.apk)；SHA-256：`cbd90bf3d6e7e6fbea2f6d13d9dd8a6ef795ad394c7555abf28697f5c2bf4e6e`。本次计时、后续生命周期测试和交付 APK 一致。
- [完整本轮文件清单](D:/yaoanshi/tmp/pharmacist-android/changed-files.txt)；共享文件中的既有改动保留。未提交、推送、合并。

## 证据

- [锁屏原始结果](D:/yaoanshi/tmp/pharmacist-android/lock-screen-results.json)
- [断线补收结果](D:/yaoanshi/tmp/pharmacist-android/reconnect-results.json)
- [通知点击与会话生命周期](D:/yaoanshi/tmp/pharmacist-android/native-lifecycle-results.json)
- [功能检查清单](D:/yaoanshi/tmp/pharmacist-android/qa-checks.json)
- [最终手机列表](D:/yaoanshi/tmp/pharmacist-android/native-queue-final.png)、[通知进入详情](D:/yaoanshi/tmp/pharmacist-android/native-notification-detail.png)、[最终 APK 风险卡展开](D:/yaoanshi/tmp/pharmacist-android/native-risk-expanded.png)、[媒体流程](D:/yaoanshi/tmp/pharmacist-android/mobile-media.png)

## 运行边界

当前为单台手机 USB 本地演示，需要电脑服务和 USB 转发保持可用。公网/厂商推送、其他机型、发布签名，以及划掉应用、强制停止或重启恢复不在本轮。OCR/提醒/截图等已有改动及无关 controller EOF 警告保留。

[构建、启动和 USB 恢复说明](D:/yaoanshi/frontend/pharmacist/README.md)。当前本次拥有的 OCR/backend/patient/pharmacist 服务已恢复。停止命令：`powershell -NoProfile -ExecutionPolicy Bypass -File ops/local-ocr/stop.ps1`（保留数据库/存储）。
