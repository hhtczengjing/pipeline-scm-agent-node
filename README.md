# Pipeline SCM Agent Node

一个独立的 Jenkins 插件：让普通 Pipeline 的 **Pipeline script from SCM** 在指定 agent 上完成 Jenkinsfile 的预 checkout，而不是在 Jenkins built-in node（master）上读取。

本插件不修改、不重新打包 `workflow-cps`，也不依赖 `list-git-branches-parameter`。

## 使用场景

controller 无法访问内网 Git，但 agent 可以访问。即使 Jenkinsfile 中的 `agent` / `node` 块最终运行在可访问 Git 的节点上，Jenkinsfile 自身的加载仍可能提前失败，因为：

- lightweight checkout 通过 `SCMFileSystem` 在 controller 读取；
- 关闭 lightweight 后，`CpsScmFlowDefinition` 的完整 checkout 仍默认使用 `Jenkins.get()`。

本插件在 `CpsScmFlowDefinition` 创建 `CpsFlowExecution` 前接管该流程，把完整 checkout 路由到所选 agent。

## 配置

### 全局默认值

**Manage Jenkins → System → Pipeline SCM Agent Node → Default Agent Node**

- 留空：使用 built-in node，保持原生行为；
- 填写精确节点名或精确 label：选择第一台在线且 channel、root path 可用的 agent；
- 不支持 `git && linux` 这类完整 label 表达式；
- 不过滤离线节点，便于保留旧配置。

### 任务级覆盖

普通 Pipeline 任务配置页：

**Jenkinsfile Checkout Agent Node**

优先级：

```text
任务级非空值 > 本插件全局值 > built-in node
```

- 任务留空：继承全局值；
- 任务填写节点名/label：覆盖全局；
- 填写 `(built-in)`：即使全局配置了 agent，也强制使用 built-in node。

节点不存在、离线或 checkout 失败时，构建直接失败并在日志中说明，不会静默回退到 controller。

> 本插件与 `list-git-branches-parameter` 的全局 Agent Node 配置**完全独立**。如果两个插件都要使用同一节点，请分别填写。

## 行为与限制

- 只支持**普通 standalone Pipeline** 的 “Pipeline script from SCM”。
- **不支持 Multibranch Pipeline 的分支构建**；这些构建使用 `SCMBinder`，不经过本插件接管的 `CpsScmFlowDefinition` 路径。
- 不覆盖 multibranch scanning、organization folder 索引、Global Pipeline Library 获取。
- 不改变 Jenkinsfile 中 `agent` / `node` 的实际执行位置。
- 远程路由时，即使启用了 lightweight checkout，也会在 agent 的独立 `...@script` workspace 中执行完整 checkout。
- 保留 SCM retry、poll/changelog 标记和 SCMListener checkout 记录。
- 不处理其他参数插件，也不保证 SCM 轮询中所有独立于 preflight checkout 的 controller 操作都被路由。
- 首版不向 flow start node 添加 upstream 的 `WorkspaceActionImpl`；构建日志会打印实际远程 workspace，后续 `node` 步骤的 workspace 展示不受影响。

## 构建与测试

要求：

- JDK 11（主插件）；
- JDK 21（Jenkins 2.554 兼容测试）；
- Maven 3.x。

主构建：

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@11/libexec/openjdk.jdk/Contents/Home
mvn clean verify
```

产物：

```text
target/pipeline-scm-agent-node.hpi
```

一键执行 legacy 完整测试和 modern 冒烟测试：

```bash
bash scripts/verify.sh
```

可用 `JAVA11_HOME`、`JAVA21_HOME` 环境变量覆盖默认 JDK 路径。

### 已验证的版本

- legacy：Jenkins `2.346.3`、workflow-cps `3536.vb_8a_6628079d5`、workflow-job `1207.ve6191ff089f8`，JDK 11；
- modern：Jenkins `2.554`、workflow-cps `4275.vb_0565eb_a_3d36`、workflow-job `1571.vb_423c255d6d9`，JDK 21。

其他版本需要单独验证。

自动化测试覆盖节点继承与覆盖、离线/不存在节点、权限、旧任务 XML、真实本地 Git 仓库经 DumbSlave checkout、lightweight 绕过、路径逃逸、replay/其他 flow factory 顺序和 modern Jenkins 加载。

真实内网 Git 的 HTTPS/PAT、SSH 私钥、`known_hosts`、agent Git 可执行文件，以及 SCM 轮询/changelog，仍应在测试 Jenkins 中手工验收。

## GitHub Actions

- 推送到 `master` / `main`、提交 PR 或手动运行 workflow 时，会执行 JDK 11 主构建和 JDK 21 modern 兼容测试，并上传 HPI artifact，保留 30 天。
- artifact 名称为 `pipeline-scm-agent-node-<commit-sha>`，其中包含 `pipeline-scm-agent-node-<version>.hpi`。
- 发布 tag 必须与根 `pom.xml` 中的非 SNAPSHOT 版本一致。例如发布 `1.0.0`：先将根 `pom.xml` 的项目版本，以及 `compat/modern/pom.xml` 的项目版本和主插件依赖版本统一改为 `1.0.0` 并提交，然后执行：

  ```bash
  git tag v1.0.0
  git push origin v1.0.0
  ```

- tag 构建成功后会创建 GitHub Release 并上传 HPI；Release 已存在时覆盖同名资产。其他不匹配的 `v*` tag 会在版本校验阶段失败。

## 安装

1. 执行 `mvn clean verify` 得到 HPI。
2. 在 **Manage Jenkins → Plugins → Advanced settings → Upload Plugin** 上传 HPI。
3. 按提示重启 Jenkins。
4. 配置全局或任务级 Agent Node。
5. 确认没有同时修改或替换 `workflow-cps`。
