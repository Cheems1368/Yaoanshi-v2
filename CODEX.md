# 药按时 · Codex 工作入口

默认用简体中文沟通，技术名词、文件名和代码标识可沿用英文。工作树、变更边界、技能启用范围和本机归档规则以本树 [AGENTS.md](AGENTS.md) 为准。

## 开工顺序

1. 先核对实际检出和本地改动。在当前工作树执行以下命令，保留用户未提交及未跟踪的成果。

   ```powershell
   git worktree list
   git status --short --branch
   git rev-parse --show-toplevel
   git rev-parse HEAD
   ```

2. 研发任务先读本树 [progress.txt](progress.txt) 和 [实施顺序](<Standard document/IMPLEMENTATION_PLAN.md>)，再按 AGENTS.md 的任务矩阵选择正式文档。纯竞赛整理先读本树的比赛相关/AGENTS.md 和比赛相关/INDEX.md。缺少这些文件时按根目录交接规则处理。
3. 唯一项目知识库为 `Standard document/*.md`。不使用或重建 `docs/`。临时计划留在会话中。[历史报告](reportdocs/README.md)只供追溯，旧结论须按当前版本核对。
4. 编辑前说明假设、涉及文件和验证步骤。完成后更新本树进度，交接基线、变更文件、相关契约、验证结果、未覆盖风险和下一步。分支验证、主线集成和上线分别记录。

## 实现边界

- 新后端工作放在 `backend-v2` 的 `com.medicine` 下。未经明确批准不改冻结的 `backend`，不把旧后端代码复制到新后端。启动装配和外部适配沿用现有结构，保持 `api → service → repository/domain` 的依赖方向，业务逻辑不放入 `common` 或 `config`。
- 患者及家属接口使用 `/app-api/**`，药师及医生使用 `/admin-api/**`。新接口沿用 `CommonResult<T>` 和明确的 DTO，控制器不直接暴露实体。变更先核对[后端契约](<Standard document/BACKEND_STRUCTURE.md>)，不得静默修改路由前缀或公共 DTO。
- 保留公共名称 `TokenPair`、`BindPatientRequest`、`MedicationPlanDTO`、`DoseTaskDTO`、`CheckinRecordDTO`、`PrescriptionDTO`、`HelpOrderDTO`。确需变更时先同步契约和兼容方案。
- 患者端位于 `frontend/huanzhe`，药师 Web 与 Android 工单共用 `frontend/pharmacist`，医生 Web 位于 `frontend/yisheng/web-admin`。页面通过服务模块调用 API，避免硬编码地址。路由和菜单按[应用流程](<Standard document/APP_FLOW.md>)核对，依赖版本查[技术栈](<Standard document/TECH_STACK.md>)。

## 验证入口

从当前工作树根目录按变更范围选用，先跑最快的相关检查。更多门禁见 [TESTING.md](TESTING.md)。

```powershell
mvn -q -DskipTests compile -f backend-v2/pom.xml
mvn test -f backend-v2/pom.xml
npm --prefix frontend/huanzhe run test:unit:ci
npm --prefix frontend/huanzhe run build
npm --prefix frontend/pharmacist run build
npm --prefix frontend/yisheng/web-admin run build
```

本地冒烟命令为 `pwsh -File ./ops/scripts/phase4-local-run.ps1`。端到端脚本位于 `frontend/huanzhe/scripts/e2e-*.mjs`。运行前核对脚本适用版本、服务归属、端口、数据库和输出隔离。历史复现脚本可能断言修复前的行为，先读适用条件。
