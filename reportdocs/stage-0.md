# 2026-12-12 研发0恢复说明

[全部报告](README.md) · [本阶段实验目录](D:/yaoanshi-workspace/0/) · [离线环境恢复](D:/yaoanshi-workspace/README.md)

在含 ead0620ec3527d51908365b44f6c7adc6a969590 的本机 Git 仓库根目录运行。使用短路径且目标必须尚不存在。脚本使用临时索引，不切换分支。成功时输出 repo 4784 0 [] 和 models 3 0 []。已验证副本位于 D:/yaoanshi-workspace/0v，包含本轮独立构建产物。原 0x 和本目录下 restore 为失败副本，已分别压缩至 D:/yaoanshi-workspace/archive/failed-0x.zip 与 D:/yaoanshi-workspace/archive/failed-restore.zip，禁止作为基线。

    Set-Location D:/yaoanshi
    python D:/yaoanshi-workspace/0/restore.py D:/yaoanshi-workspace/tmp0

需一起保留 manifest.json、eol.json、delta.zip 和 restore.py，以及上述 Git 提交。delta.zip 的 SHA-256 为 A6E072C9C68E40B6D2F5159CD3491FDDE02CF8B6ABE42BD9FCA055643B9299E7。包含 111 项修改、129 项新增与三个模型，删除由 manifest 指示。快照时间早于本轮进度回写。snapshot.py 仅记录采集方式。演示材料 2180 项只有哈希清单。凭证、本地配置、忽略的运行产物、数据库内容、依赖缓存及历史证据目录不在增量包内。原始文件、Git 对象和快照均在同一磁盘，不能防范磁盘丢失。

## 本机复验

使用本机 JDK 21、Maven、Node/npm 缓存、RapidOCR 虚拟环境与 Docker 本地镜像。确保测试端口空闲。在恢复的新目录运行以下命令，每步退出码应为 0。

    Set-Location D:/yaoanshi-workspace/tmp0/repo
    mvn -o -q -f backend-v2/pom.xml package
    foreach ($app in 'huanzhe','pharmacist','yisheng/web-admin') {
        Push-Location "frontend/$app"
        try { npm ci --offline --ignore-scripts --no-audit --no-fund; if ($LASTEXITCODE) { throw $app } } finally { Pop-Location }
    }
    Copy-Item D:/yaoanshi-workspace/0/smoke.py ../smoke.py
    python -u ../smoke.py

本轮验收记录在 D:/yaoanshi-workspace/0v。backend-v2 的 target/surefire-reports 共 45 份 XML、219 测试，失败、错误、跳过均为零。OCR 单测 4 项通过，另从原树读取合成处方，恢复模型输出 18 个文本块。api.out 显示预建 system_* 空表后以 V1 为基线，执行 V2–V15。MySQL 28306、Redis 26379、MinIO 29000、OCR 19090、API 28080、患者/医生/药师 23001–23003 均仅本机使用。旧后端指向未启动的 28081。Redis 和 MinIO 独立写读通过，后端和 OCR 健康通过，三端未登录 API 与直连均为 401，响应业务码一致。WS 指向本机 28080，未测登录、WS 消息、旧后端或业务流程。脚本退出即释放模拟数据和服务。
