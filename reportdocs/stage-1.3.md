# E09 · 研发 1.3 自报筛查与工单优先级

[全部报告](README.md) · [本阶段实验目录](D:/yaoanshi-workspace/1.3/) · [离线环境恢复](D:/yaoanshi-workspace/README.md)

2026-12-12，D:/yaoanshi，codex/sec-005-ai-data-boundary @ ead0620ec3527d51908365b44f6c7adc6a969590 加当前本地增量。[修复前 E08](stage-1.2.md) · [改动文件](D:/yaoanshi-workspace/1.3/files.md) · [源码哈希](D:/yaoanshi-workspace/1.3/manifest.json) · [隔离包哈希](D:/yaoanshi-workspace/1.3/jar.sha256) · [后端测试](D:/yaoanshi-workspace/1.3/backend-tests.log)

## 结果

[第一轮](D:/yaoanshi-workspace/1.3/round1) 与 [第二轮](D:/yaoanshi-workspace/1.3/round2) 各 14 组，断言全部通过，归一化结果一致。每轮原始产出 14 份 JSON、45 张截图。现保留两轮 28 份 JSON 及下文引用的 3 张截图，见[留存文件 SHA-256](D:/yaoanshi-workspace/1.3/hashes.json)。慢查询登记分别耗时 4067 ms、4078 ms。A13 每轮 20 张工单中紧急 10、待核 1、中风险 1、普通 8。首次慢查询试跑因连接关闭导致回滚异常覆盖超时，修复并补测试后另起两套新环境，前期试跑不计入上述结果。

后端隔离包 229 项测试、患者端 22 项单测及两端构建通过。药师复筛记录的中文显示在首轮进入复筛用例前同步，复核以当前 513 个源码及脚本文件摘要为准。未做生产压测、断网通知送达、原生设备或临床验证。尚未集成、部署。草稿转移、换版与历史任务仍待后续阶段。

## 验证设计

独立临时 MySQL V16、Redis、MinIO、本机 API 与 Chromium，沿用 E08 的模拟药名及内置规则探针。患者端和药师端两个页面入口均使用本地代理。电脑和手机为浏览器视口。药师手机端以移动路由验证。数据库、网络和端口按轮次串行释放。使用已有前端依赖和本机模型，排除本地私有应用配置。未验证原生安装包或真实临床效果。

| 编号 | 输入及断言 | 首轮原始记录 |
|---|---|---|
| A01 | 无背景单药，无命中按普通入队 | [记录](D:/yaoanshi-workspace/1.3/round1/A01.json) |
| A02、A03 | 同批两种顺序，均命中一对，详情与入队一致 | [正序](D:/yaoanshi-workspace/1.3/round1/A02.json) · [逆序](D:/yaoanshi-workspace/1.3/round1/A03.json) |
| A04、A05 | 已生效正式计划和有效自报背景分别命中 | [计划](D:/yaoanshi-workspace/1.3/round1/A04.json) · [自报](D:/yaoanshi-workspace/1.3/round1/A05.json) |
| A06 | 其他待审核批次命中，带 PENDING 来源，紧急入队 | [患者提示](D:/yaoanshi-workspace/1.3/round1/A06-alert.png) · [记录](D:/yaoanshi-workspace/1.3/round1/A06.json) |
| A07、A08 | 增加无关项不掩盖命中，重复药名保留三行，仅提示一次 | [无关项](D:/yaoanshi-workspace/1.3/round1/A07.json) · [重复](D:/yaoanshi-workspace/1.3/round1/A08.json) |
| A09 | 浏览器初筛超时，患者继续后服务端返回 409，确认后紧急入队 | [记录](D:/yaoanshi-workspace/1.3/round1/A09.json) |
| A10 | 临时规则表不可读，仍可查看详情，先待核，拒绝直接接收和转移回写。恢复后点击复筛更新到高风险 | [记录](D:/yaoanshi-workspace/1.3/round1/A10.json) · [复筛后](D:/yaoanshi-workspace/1.3/round1/A10-rescreened.png) |
| A11、A12 | 客户端低报和高报均无效。高风险未确认不建单，两次并发确认得到同一工单 ID | [低报](D:/yaoanshi-workspace/1.3/round1/A11.json) · [高报](D:/yaoanshi-workspace/1.3/round1/A12.json) |
| A13 | 临时调整模拟规则等级；每页 3 条遍历队列，四档齐全且无重复。手机标签、待核按钮禁用、重复失败、通用结单拦截、部分撤回、并发复筛及确认终态 | [记录](D:/yaoanshi-workspace/1.3/round1/A13.json) · [手机](D:/yaoanshi-workspace/1.3/round1/A13-mobile-pending.png) |
| A14 | 最小临时表验证 V16 历史回填，含紧急、普通、已结束和其他类型。告警升级重新确认，临时写入约束触发整单回滚，重试成功。跨患者撤回被拒。规则读取注入 7 秒延迟，超时后登记为待核 | [记录](D:/yaoanshi-workspace/1.3/round1/A14.json) |

## 复核方法

2026-12-13 整理后，test.ps1 固定调用 1.3 归档脚本，浏览器测试仍通过目录联接使用主工程前端依赖。使用未用过的阶段名和输出名。启动脚本先检查端口、建立独立容器，测试脚本校验回环地址、容器名、临时自动回收属性及映射。只对本机一次性模拟库执行故障注入。请勿指向演示或业务库。

```powershell
# 终端一
python -u D:/yaoanshi-workspace/1.3/run.py trial03
# 终端二，等待 ready trial03
try {
    pwsh -File D:/yaoanshi-workspace/1.3/test.ps1 trial03 '' trial03
    if ($LASTEXITCODE) { throw '回归未通过' }
} finally {
    New-Item -ItemType File D:/yaoanshi-workspace/1.3/trial03.stop
}
```

以 [compare.py](D:/yaoanshi-workspace/1.3/compare.py) 核对 round1 和 round2。比对告警、详情、排位、迁移结果、各阶段药品与工单状态、事件、任务及筛查数据，忽略自增 ID、时间戳和并发请求先后。默认只读校验归档源码与留存材料。追加 --check-worktree 可核对当前工作树是否仍与当时受测的源文件一致。模拟中对规则评级的修改仅用于测试排序。历史迁移测试覆盖回填逻辑，不等同于生产数据升级演练。
