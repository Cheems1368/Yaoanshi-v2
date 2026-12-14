# Global rules for codex

## Operating principles

- Prefer small, reviewable diffs. Avoid sweeping refactors unless explicitly requested.
- Before editing, identify the file(s) to change and state the plan in 3-6 bullets.
- Never invent APIs, configs, or file paths. If unsure, search the repo first.
- Keep changes consistent with existing style and architecture.

## Safety and secrets

- Never paste secrets, tokens, private keys, `.env` values, or credentials into code or logs.
- If a task requires secrets, ask me to provide them via environment variables or approved secret tooling.
- Do not add analytics, telemetry, or network calls unless I ask.

## Code quality bar

- Add or update tests for behavior changes when the project has tests.
- Prefer type safety and explicit error handling.
- Add comments only when the intent is non-obvious.

## Build and run etiquette

- If you need to run commands, propose the exact command and why.
- When you make changes that may break build, run the fastest relevant check first.

## Output formatting

- For code changes: include a short summary + list of files changed.
- For debugging: include hypotheses, experiments run, and the minimal fix.

## My preferences

- I like concise explanations, concrete steps, and copy-pastable commands.
- Default language for explanations: Chinese.

## Standard knowledge base

The only project knowledge base is `Standard document/*.md`.
The `docs/` tree has been removed and must not be consulted as project knowledge, reference storage, or a plan output location.

Task-to-document lookup matrix:

- Product scope, user stories, success criteria, non-goals: `Standard document/PRD.md`
- Pages, routes, user flows, triggers, success/error paths: `Standard document/APP_FLOW.md`
- Dependencies, versions, build tools, runtime requirements: `Standard document/TECH_STACK.md`
- UI tokens, components, layout, responsive rules: `Standard document/FRONTEND_GUIDELINES.md`
- Database, API, DTO, auth, storage, migrations: `Standard document/BACKEND_STRUCTURE.md`
- Build order, phase sequence, validation gates: `Standard document/IMPLEMENTATION_PLAN.md`

Workflow rules:

- Read `progress.txt` before implementation work to recover current state.
- Read `Standard document/IMPLEMENTATION_PLAN.md` for phase/order constraints.
- Then read only the task-relevant formal documents from the matrix above.
- Temporary implementation plans stay in the conversation; only durable build sequence changes belong in `Standard document/IMPLEMENTATION_PLAN.md`.

## 项目、工作树与竞赛协作

### 先确定任务入口

- 软件开发、缺陷和部署按上面的正式文档矩阵执行。纯竞赛整理先读同一工作树的 [竞赛约定](比赛相关/AGENTS.md) 和 [工作台](比赛相关/INDEX.md)。涉及实现、数字或技术选型时再核对项目进度、正式契约、代码和原始证据。无需每轮通读所有材料。
- 正式文档定义应有行为，当前版本代码说明已实现范围，同版测试和运行记录证明实际结果。三者不符时记录差异、版本和待办，不能用现状覆盖需求，不能用需求证明实现。用户新决策先记为已决待实现，影响正式契约时同步对应文档。
- `progress.txt` 只描述所在工作树的执行状态。竞赛目录负责候选、批注、证据和交付。竞赛候选经确认纳入研发顺序后才进入开发。工程优先级、竞赛优先级和历史 MVP 阶段分别标注。
- 同一事实只维护一份原始记录。普通工程变动只更新受影响的正式文档和进度。改变参赛表述、实测结果或技术选择时，同轮按编号更新竞赛索引。若当前树缺少竞赛目录，先在本树进度记待回写项、来源和目标编号，集成时核对，禁止在其他树盲写或另建副本。

### 分支与并行运行

1. 开工先核对 `git worktree list`、`git status --short --branch`、`git rev-parse --show-toplevel`、`git rev-parse HEAD`。冲突时以实际检出为准。旧 PR、远端缓存、目录名及进度中的分支名不能证明已集成。
2. 产品维护一条交付主线 `main`。竞赛是同一软件的使用场景，不单独维护一套业务代码。普通任务使用已确认的工作树。需要隔离时从核实过的基线创建短期 `codex/<任务>` 分支，每棵树只承载一个可验收的改动。发布或演示记录确切版本与配置，不长期分叉。
3. 分支只继承提交。若所需成果含本地修改、未跟踪文件或本地模型，先清点并核验可恢复快照，包含必要新增、删除和二进制差异，排除凭证和敏感资料。未形成可重建基线前留在原树，不从裸 HEAD 假定复制成功。保留用户改动，不擅自清理、切换、提交、推送、合并或移除工作树。
4. 并行启动前核对服务归属及资源清单。每棵树使用独立端口、前端代理及 API/WS 目标、测试库、Redis 命名空间、对象存储桶或前缀、输出和证据目录。不能确认隔离时改为串行或使用独立实例。启动迁移前确认目标库，禁止复用演示数据做破坏性验证。只停止本任务启动的进程。
5. 交接写明基线、变更范围、验证命令和结果、未覆盖风险、下一步。集成时按目标树重算当前状态，保留各分支带日期的历史，按实际执行顺序核对迁移版本及接口，再跑受影响的跨端回归。分支通过、主线集成、部署上线分别记账。

### 本机目录与归档

- 主目录只放现有工程、正式文档、竞赛工作台和有明确引用的资产。禁止在盘符根目录、项目根目录按阶段散放副本、截图、日志、压缩包。已有工具约定的产物路径继续沿用，零散临时文件放在被忽略的 `.local/` 下，不另建知识库。
- 本机外部辅助目录统一为 `D:/yaoanshi-workspace/`，索引见该目录的 README.md。隔离验证在其下使用短路径和未占用的运行目录，先检查最长路径、磁盘空间、端口和目录链接。普通验证优先复用已核验的构建和依赖，必须复制时记录原因和版本，排除凭证及私有配置。Git 工作树按独立规则管理。
- 阶段报告和专项验收统一从 [报告总目录](reportdocs/README.md) 进入。每个节点保留一份结论，复跑条件和原始数据通过链接关联。外部工具维护的原件直接链接，避免再复制。报告用于追溯，产品与实现依据仍查正式文档。
- 历史复跑按阶段锁定受测代码、测试脚本、断言和依赖版本。启动脚本从自身目录定位同版文件，避免工作目录变化时误用当前开发版。新结果写入独立目录，保留修复前反例。缺少同版材料时标注限制，不用新结果替代历史记录。
- 移动或精简前先核对报告、脚本和索引的引用，按原清单验证内容。清理后检查链接、脚本取件路径和留存哈希，再运行已有的只读比对。清单变动须说明原因，不能通过重新生成哈希消除校验失败。交接时分清历史记录复核、环境恢复和实际重跑。
- 收尾停止本次服务，按结论保留最小证据。记录版本、环境、样本、复跑入口、结构化结果、限制和必要哈希。保留支撑结论的反例及关键画面；无独立价值的重复截图、调试日志、试跑输出和临时副本在核验后回收。清理前检查引用、目录联接及可恢复性，不跟随联接，不删唯一材料或用户文件。迁移映射按恢复需要保留，复核时只读校验。
- 交接检查项目根目录和辅助目录新增项，记录保留原因、未释放资源和恢复方法。既有 OCR、T9 工作树保持原位，另有明确安排后再处理。

## Skills

Only the skills listed below are enabled by default for this repository.
Any skill not listed here should be treated as temporarily disabled unless I explicitly ask to enable it again.

Core set for this repo:

- `medicine-contract-and-architecture`
- `Code`
- `security-best-practices`
- `brainstorming`
- `writing-plans`
- `executing-plans`
- `playwright-interactive`
- `doc`
- `1password`
- `frontend-design`
- `spreadsheet`
- `Memory`

On-demand set for this repo:

- `gh-fix-ci`
- `session-logs`
- `security-auditor`
- `ui-ux-pro-max`
- `find-skills`
- `skill-manager`

### Available skills

- `1password`: Set up and use 1Password CLI (`op`). Use when installing the CLI, enabling desktop app integration, signing in, or reading/injecting secrets via `op`. (file: `C:/Users/Z5089/.agents/skills/1password-1.0.1/SKILL.md`)
- `Code`: Coding workflow with planning, implementation, verification, and testing for clean software development. (file: `C:/Users/Z5089/.agents/skills/code-1.0.4/SKILL.md`)
- `Memory`: Infinite organized memory that complements built-in memory with categorized storage. (file: `C:/Users/Z5089/.agents/skills/memory-1.0.2/SKILL.md`)
- `brainstorming`: Must be used before creative work, feature work, or behavior changes to clarify intent and design before implementation. (file: `C:/Users/Z5089/.agents/skills/brainstorming-0.1.0/SKILL.md`)
- `doc`: Use when reading, creating, or editing `.docx` documents, especially when formatting fidelity matters. (file: `C:/Users/Z5089/.codex/skills/doc/SKILL.md`)
- `executing-plans`: Use when you already have a written implementation plan and need to execute it with checkpoints. (file: `C:/Users/Z5089/.agents/skills/executing-plans-0.1.0/SKILL.md`)
- `find-skills`: Helps discover installable skills when a missing capability is explicitly being searched for. (file: `C:/Users/Z5089/.agents/skills/find-skills/SKILL.md`)
- `frontend-design`: Create distinctive, production-grade frontend interfaces while respecting the existing visual system. (file: `C:/Users/Z5089/.agents/skills/frontend-design-3-0.1.0/SKILL.md`)
- `gh-fix-ci`: Use when debugging or fixing failing GitHub PR checks that run in GitHub Actions. (file: `C:/Users/Z5089/.codex/skills/gh-fix-ci/SKILL.md`)
- `medicine-contract-and-architecture`: Spring Boot 3 backend-v2 architecture governance, API contract enforcement, and dual-backend routing rules for the medicine project. (file: `C:/Users/Z5089/.codex/skills/medicine-contract-and-architecture/SKILL.md`)
- `playwright-interactive`: Persistent browser and Electron interaction for iterative UI debugging. (file: `C:/Users/Z5089/.codex/skills/playwright-interactive/SKILL.md`)
- `security-auditor`: Security scanner and reviewer for vulnerabilities, auth flows, input validation, and OWASP-style issues. (file: `C:/Users/Z5089/.agents/skills/security-auditor-1.0.0/SKILL.md`)
- `security-best-practices`: Perform language and framework specific security best-practice reviews and suggest improvements. (file: `C:/Users/Z5089/.codex/skills/security-best-practices/SKILL.md`)
- `session-logs`: Search and analyze your own session logs using `jq`. (file: `C:/Users/Z5089/.agents/skills/session-logs-1.0.0/SKILL.md`)
- `skill-manager`: Lifecycle manager for GitHub-based skills; use to scan, check updates, and perform guided upgrades. (file: `C:/Users/Z5089/.codex/skills/skill-manager/SKILL.md`)
- `spreadsheet`: Use when tasks involve creating, editing, analyzing, or formatting spreadsheets (`.xlsx`, `.csv`, `.tsv`). (file: `C:/Users/Z5089/.codex/skills/spreadsheet/SKILL.md`)
- `ui-ux-pro-max`: UI/UX design guidance for polished interfaces, information architecture, component specs, and accessibility. (file: `C:/Users/Z5089/.agents/skills/ui-ux-pro-max-0.1.0/SKILL.md`)
- `writing-plans`: Use when you have requirements for a multi-step task and need a plan before touching code. (file: `C:/Users/Z5089/.agents/skills/writing-plans-0.1.0/SKILL.md`)

## How to use skills

- Trigger rules: If I name a skill explicitly, or the task clearly matches one of the enabled skills above, use it for that turn.
- If a skill is not listed in this file, treat it as disabled for this repository unless I explicitly ask to re-enable it.
- Read only the minimum necessary part of a skill's `SKILL.md` to follow the workflow.
- Keep context small and load only the files needed for the current task.
