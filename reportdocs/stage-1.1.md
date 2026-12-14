# 研发 1.1 · 药师计划筛查异常复验

[全部报告](README.md) · [本阶段实验目录](D:/yaoanshi-workspace/1.1/) · [离线环境恢复](D:/yaoanshi-workspace/README.md)

2026-12-12，D:/yaoanshi 的 codex/sec-005-ai-data-boundary @ ead0620ec3527d51908365b44f6c7adc6a969590 加本地修改。仅本机模拟。阶段 0 基线见 D:/yaoanshi/reportdocs/stage-0.md。本目录 phase11.zip 包含相对该基线需要覆盖或新增的 12 个文件，包含本轮进度。hashes.json 列出文件和原始证据 SHA-256。只在空目录恢复阶段 0，再向其 repo 子目录应用增量。请勿直接覆盖开发树。

## 结果

- before.jsonl 记录 11 组修复前故障，均成功启用了新版本，任务数由 30 增至 60。初次定位登录和响应码的试跑未计入。
- after-final.jsonl 记录 21 组独立模拟患者。timeout、offline、http、business、null、missing、type、invalidCard、server 均未发送启用请求。cancel、switch 未启用。recheck 在预检成功后让规则表暂时不可用，事务内复筛阻断。direct、create、update 均收到 40036。上述 15 组计划状态、明细标识、任务全行哈希和事件完全不变。save 仅增加一个草稿、一条明细和 CREATED 事件，任务哈希不变。
- clear、confirm、double、retry、saveClear 均只启用一次，生成对应任务和一条 ACTIVATED。confirm 和 cancel 使用 V2 迁移内置高风险规则。每条记录的 old、draft 为场景初始版本 ID，calls 为筛查和启用顺序或直调路径及业务码。任务按 ID 排序，对 MySQL 输出全行计算 SHA-256，不持久化任务正文。前后两次环境独立，按病例名比对，不能跨库比较 ID 和时间。
- 已知问题：clear 中 62、63 均为 ACTIVE。旧计划替换 SQL 使用目标状态，后续需独立处理换版和任务边界。没有新增后端风险确认凭据，未验证规则版本绑定、处方复核或临床效果。仅验证 Web，未做真机、主线集成或部署。
- red.log、green.log、verify.log 分别记录定向修复前 5/8 失败、修复后 8/8 通过、全量 224/224 通过且覆盖率门槛通过。build-final.log 药师端构建成功，有分包体积提醒。family.log 为既有用药家庭协同回归。全仓 git diff --check 留有既存 AdminDrugCatalogController.java 文件尾空行，12 个变更文件增量检查通过。

## 本机复验

2026-12-13 整理后，test.ps1 固定调用 1.1 副本中的测试脚本。复跑前按[离线环境恢复](D:/yaoanshi-workspace/README.md)安装 1.1 依赖。以下构建命令从隔离副本根目录运行。依赖阶段 0 的本地缓存和 Docker 镜像。隔离副本 D:/yaoanshi-workspace/1.1/repo 中 Java、Vue 和服务测试文件已按 hashes.json 核对。下列命令使用该副本的隔离 jar，源码改变后须重新同步相关文件并在副本重新打包。不得用演示库或已有共享容器替代。脚本使用临时随机容器名称，短暂改名本轮临时库的 ddi_rule 表模拟故障，完成即还原。请串行执行。

    Set-Location D:/yaoanshi-workspace/1.1/repo
    mvn -o -f backend-v2/pom.xml "-Dtest=AdminMedicationPlanServiceTest" test
    mvn -o -f backend-v2/pom.xml verify
    npm --prefix frontend/pharmacist run build
    mvn -o -f D:/yaoanshi-workspace/1.1/repo/backend-v2/pom.xml "-DskipTests" package

先检查端口 28306、26379、29000、19090、28080、23001、23013、3001 空闲。下例 replay01 每次换成未使用的名称。终端一运行至 ready。

    python -u D:/yaoanshi-workspace/1.1/run.py replay01

终端二在患者端允许的本机来源启动 Vite。23001 仅用于健康检查，患者端会话刷新需要 3001。药师端使用 23013 同源代理。

    Set-Location D:/yaoanshi-workspace/1.1/repo/frontend/huanzhe
    $env:VITE_APP_API_TARGET='http://127.0.0.1:28080'
    node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 3001 --strictPort

终端三在仓库根目录运行。复跑家庭脚本按本次名称单独保存日志。测试入口使用项目已有模拟账号，在进程环境中传递。测试后在终端二按 q 退出。

    pwsh -File D:/yaoanshi-workspace/1.1/test.ps1 replay01
    pwsh -File D:/yaoanshi-workspace/1.1/test.ps1 replay01 -family
    New-Item D:/yaoanshi-workspace/1.1/replay01.stop -ItemType File

原始用例入口为 frontend/huanzhe/scripts/e2e-plan-ddi.mjs 和 frontend/huanzhe/scripts/e2e-medication-family.mjs。测试结果仅说明本轮指定版本和场景。

