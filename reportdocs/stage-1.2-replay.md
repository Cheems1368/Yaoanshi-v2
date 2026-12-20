# 阶段 1.2 本机复跑

[全部报告](README.md) · [本阶段实验目录](D:/yaoanshi-workspace/1.2/) · [离线环境恢复](D:/yaoanshi-workspace/README.md)

[结果矩阵](stage-1.2.md) · [校验清单](D:/yaoanshi-workspace/1.2/hashes.json) · [测试脚本](D:/yaoanshi-workspace/1.2/repo/frontend/huanzhe/scripts/e2e-self-report-repro.mjs)

2026-12-13 整理后，test.ps1 固定调用本阶段归档的修复前脚本，已按原始 SHA-256 核对。首次复跑前按[离线环境恢复](D:/yaoanshi-workspace/README.md)安装 1.2 依赖。

工作树 D:/yaoanshi，版本 ead0620ec3527d51908365b44f6c7adc6a969590 加本地增量。D:/yaoanshi-workspace/1.2/repo 为隔离恢复的阶段 1.1 业务副本。首次运行前已用阶段 0 restore.py 和阶段 1.1 phase11.zip 还原并验证。使用 Maven 离线 package 和两端 npm ci --offline --ignore-scripts --no-audit --no-fund。保留本机环境依赖，见 [阶段 0](stage-0.md) 和 [阶段 1.1](stage-1.1.md)。

下列命令从 D:/yaoanshi 执行，只用于本机一次性模拟库。必须保证 3001、23013、28080、28306、26379、29000、19090、23002、28081 空闲，Docker 可用且本地镜像已准备好。每次用未使用的名称替换 trial01，禁止复用 check、replay 和历史输出目录。run.py 生成独立容器并仅对回环地址开放，测试脚本核对容器名称、自动回收配置及端口。A10、B06、B03R 临时改名测试库的规则表，随后还原。测试期间不要复用临时服务。不要将任何步骤指向演示库。

终端一运行以下命令并等到 ready trial01。

    python -u D:/yaoanshi-workspace/1.2/run.py trial01

终端二运行完整复现，测试失败也通知终端一回收服务。test.ps1 仅为本机启动包装，沿用项目模拟账号，在进程环境传递。Playwright 在 1.2 的归档脚本目录解析依赖，对隔离副本发起请求。新结果写入 D:/yaoanshi-workspace/1.2/trial01。

    try {
        pwsh -File D:/yaoanshi-workspace/1.2/test.ps1 trial01 '' trial01
        if ($LASTEXITCODE) { throw '复现未完成' }
    } finally {
        New-Item D:/yaoanshi-workspace/1.2/trial01.stop -ItemType File
    }

等待终端一输出 stopped，检查 docker ps、docker network ls 和 Get-NetTCPConnection -State Listen。compare.py 用于核对本次 evidence 和 replay 两个已保存批次，断言表示本轮观察到的行为，修复后的断言见 [1.3 报告](stage-1.3.md)，请保留此处的修复前断言。首轮被表单校验拦截、会话失效的试跑不在成例内。第二轮为最终脚本从空库连续运行的结果。

    python D:/yaoanshi-workspace/1.2/compare.py

阶段 1.2 只采集证据。没有重跑全部 Maven 单元测试、APK 或临床试用。证据包只含复现脚本、脱敏结果、截图、校验工具及说明，排除服务日志、运行凭据与模型。
