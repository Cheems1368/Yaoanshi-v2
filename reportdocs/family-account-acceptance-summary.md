# 亲情号本地交付验收（2026-10-29）

同一患者端根据手机号和已接受的关系识别亲情号，复用用药、处方、求助、自报用药、健康资料和 AI 流程。邀请确认、两名额上限、7 天有效期、单患者照护、资料代办、操作人快照和双方解绑已实现。

## 校验结果

| 项目 | 结果 |
|---|---|
| 后端 clean verify | 219 项通过，行覆盖率 66.88%（门槛 60%） |
| 患者 lint / 单元测试 / Web 构建 | 通过；22 项单元测试 |
| 药师 Web 构建 | 通过 |
| API 规则验收 | 14 组通过，含并发接受和并发名额上限 |
| 原用药／亲情号 E2E | 通过；含打卡更正、代打卡、解绑撤权、自报药转正式计划 |
| V15 真实迁移 | 隔离库 yaoanshi_ocr_validation 成功应用，V1–V14 未修改 |
| Web 操作与布局 | 患者邀请、家属确认姓名并接受、资料代办、代打卡、历史归因、解绑等待页通过；390px 无横向溢出 |
| Android | 最终 APK 安装至 Redmi K20 Pro / Android 11；验证码登录、已有会话恢复、照护视图、后台／锁屏送达、实际通知点击、代打卡同步通过 |
| 人工声音与震动 | 用户确认“声音和震动都有”；此前一次“未留意”未计作通过 |
| 退出和撤权 | 手机退出保留另一独立会话；手机主动解绑后所有会话丧失患者权限，等待页无患者数据，接收服务及照护通知清除 |

## 可核对证据

- [API 检查结果](<D:/yaoanshi/tmp/family-account/api-acceptance.json>)
- [浏览器验收数据](<D:/yaoanshi/tmp/family-account/browser-acceptance.json>)
- [手机验收数据](<D:/yaoanshi/tmp/family-account/android-acceptance.json>)
- [本次文件清单](<D:/yaoanshi/tmp/family-account/changed-files.md>)
- [患者邀请页](<D:/yaoanshi/tmp/family-account/patient-invitation.png>)、[家属照护首页](<D:/yaoanshi/tmp/family-account/family-home.png>)、[家属代办资料](<D:/yaoanshi/tmp/family-account/family-profile.png>)
- [最终手机打卡](<D:/yaoanshi/tmp/family-account/android-final-checkin.png>)、[手机解绑等待页](<D:/yaoanshi/tmp/family-account/android-unbound.png>)

手机最终有效代打卡记录：task 93，record 8，操作者“亲情号 · 李刚（儿子）”。服务端与患者/药师界面保存的是操作时姓名和关系，解绑后继续可见；证件原文不回显，也不写入审计。浏览器未观察到运行错误。

锁屏测试使用隔离患者及测试计划；为了触发 30 分钟阈值，使用已过期时间点的测试任务，并对一条测试剂次调整时间。验证的是服务端阈值和真实后台接收，不表示真实等待了 30 分钟。最终声震观察任务在手机锁屏后创建，系统送达后收到用户人工确认。

## APK

- [app-debug.apk](<D:/yaoanshi/frontend/huanzhe/android/app/build/outputs/apk/debug/app-debug.apk>)
- 大小：7,605,258 bytes
- SHA-256：`EA0D7AF23190A60F50C25F1131991E5940893FBFAF0E006F7BBB9934BA02705E`
- 同一患者 App，包名 `com.yaoanshi.patient`；手机当前处于亲情号已解绑后的等待邀请页。

## 交付边界

当前资格验证基于本地 USB 反向转发和现有隔离服务栈；其他 Android 版本、厂商推送、强停／重启恢复及公开部署未纳入本次资格验证。已有 OCR、提醒和药师 Android 改动保留；全部改动留在本地，没有提交、推送或合并。缺少历史姓名快照的老记录按已有信息展示，不编造归因。
