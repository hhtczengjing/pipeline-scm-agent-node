# Pipeline SCM Agent Node 独立插件设计

日期：2026-12-30
状态：待批准

## 意图与原因

普通 Pipeline 任务使用 **Pipeline script from SCM** 时，Jenkinsfile 的获取发生在 `agent` / `node` 分配之前：

- lightweight checkout 通过 `SCMFileSystem` 在 controller 读取；
- 关闭 lightweight 后，`CpsScmFlowDefinition` 仍把 full checkout 节点硬编码为 `Jenkins.get()`。

因此，即使 Jenkinsfile 后续的 `node` 块运行在可访问内网 Git 的 agent 上，controller 无法访问 Git 时仍会在加载 Jenkinsfile 阶段失败。

本项目交付一个**完全独立**的 `pipeline-scm-agent-node` 插件，为普通 Pipeline 任务提供全局和任务级节点配置，使 Jenkinsfile 的预 checkout 可以在指定 agent 上完成。

现有 `list-git-branches-parameter` 定制插件已经独立实现分支参数节点选择。新插件**不依赖、不读取、不复用其全局配置**；两个插件的全局节点需要分别填写，节点解析代码也各自维护。

## 目标

- 提供独立的 **Pipeline SCM Agent Node** 全局配置。
- 普通 Pipeline 任务可配置 **Jenkinsfile Checkout Agent Node**。
- 解析顺序：任务级非空值 > 本插件全局值 > built-in node。
- `(built-in)` 可覆盖全局默认，强制使用 built-in node。
- 支持精确节点名或精确 label；节点名优先，label 选择第一台在线且 channel、root path 可用的 agent。
- 远程路由时，在目标 agent 的独立 SCM workspace 完整 checkout，读取 Jenkinsfile 并创建 `CpsFlowExecution`。
- 保留 upstream 的 SCM retry、`poll`、`changelog`、SCMListener checkout 记录和 Jenkinsfile 路径安全检查。
- 节点不存在、离线或 checkout 失败时，在构建日志中明确报错，不静默回退 controller。
- 未配置远程节点时完全走 `CpsScmFlowDefinition` 原生逻辑，包括 lightweight checkout。
- 主 HPI 同时保留 Jenkins 2.346 / workflow-cps 3536 与 Jenkins 2.554 / workflow-cps 4275 的兼容性，并分别验证。

## 非目标

- 不修改、不重新打包 `workflow-cps`。
- 不依赖 `list-git-branches-parameter`，也不共享其全局配置或 Java 类。
- 不改变 Jenkinsfile 中 `agent` / `node` 的实际构建位置。
- 不支持完整 label 表达式、多节点并发查询或失败后自动切换到另一台节点。
- 不覆盖 Multibranch Pipeline 的分支构建；它们使用 `SCMBinder`，不经过 `CpsScmFlowDefinition` / `CpsFlowFactoryAction2`。
- 不覆盖 multibranch scanning、organization folder 索引、Global Pipeline Library 获取。
- 不处理其他参数插件或 SCM 轮询中独立于本次 preflight checkout 的 controller 操作。
- 不把 lightweight `SCMFileSystem` 读取搬到 agent；远程路由时统一 full checkout。

## 约束与兼容基线

- legacy 构建和测试：Jenkins `2.346.3`、JDK 11、`workflow-cps 3536.vb_8a_6628079d5`、`workflow-job 1207.ve6191ff089f8`。
- modern 验证：Jenkins `2.554`、JDK 21+、`workflow-cps 4275.vb_0565eb_a_3d36`。
- 主插件以 legacy 基线和 JDK 11 编译，只使用两组版本中均存在且签名一致的 API。
- 已核对以下 API 在新旧版本中存在：
  - `CpsFlowFactoryAction2.create(FlowDefinition, FlowExecutionOwner, List<? extends Action>)`；
  - `CpsScmFlowDefinition.getScm()`、`getScriptPath()`、`isLightweight()`；
  - `CpsFlowExecution(String, boolean, FlowExecutionOwner, FlowDurabilityHint)`；
  - `TransientBuildActionFactory.createFor(Run)`；
  - `GlobalConfiguration` 的旧版 `StaplerRequest` configure 方法在 Jenkins 2.554 仍存在。
- 其他 Jenkins / workflow-cps / workflow-job 版本不自动宣称支持。
- 旧任务 XML 没有新增 JobProperty 时必须正常反序列化，行为不变。

## 方案比较

### 1. 独立插件、独立配置（采用）

新插件拥有自己的全局配置、节点解析、JobProperty 和 flow factory action；与 list 插件没有编译或运行时依赖。

优点：

- 职责单一，list 插件不需要引入 workflow-cps 依赖。
- 两个插件可独立构建、升级和卸载。
- 不会因为 list 插件的 patch/build 结构影响 Pipeline 功能的发版。
- 可以单独针对 modern Jenkins 做兼容测试，必要时可拆出 modern 构建而不影响 list。

代价：

- 两个全局配置页面需要分别设置。
- 两份节点解析逻辑会有少量重复。

这是用户明确选择的结构。

### 2. 共享路由插件 / 共享全局配置

把节点解析和全局配置抽到第三个公共插件，list 与 Pipeline 插件共同依赖。

优点是全局节点只配置一次；代价是多一个公共 HPI、构建顺序和版本兼容约束。当前只有两个使用方，且用户选择完全独立，因此不采用。

### 3. 合并进 list 定制 HPI

只交付一个 HPI，但会让分支参数插件依赖 Pipeline API，代码和发版耦合。此前已讨论，本次不采用。

## 项目结构

新建完整 Maven 插件项目，而不是沿用 list 仓库的 upstream patch 模式：

```text
/Users/zengjing/jenkins_plugins/pipeline-scm-agent-node/
  pom.xml
  README.md
  src/main/java/io/jenkins/plugins/pipelinescmagent/
  src/main/resources/io/jenkins/plugins/pipelinescmagent/
  src/test/java/io/jenkins/plugins/pipelinescmagent/
  compat/modern/pom.xml
  compat/modern/src/test/java/...
```

artifactId：`pipeline-scm-agent-node`。
包名：`io.jenkins.plugins.pipelinescmagent`。

## 设计

### 1. 独立节点配置与解析

新增：

- `PipelineScmAgentGlobalConfiguration`：Manage Jenkins → System 中的独立配置 section；
- `AgentNodeResolver`：本插件私有的节点解析工具。

解析规则：

```text
effective(projectValue):
    trimToNull(projectValue) ?: trimToNull(global.agentNode)

isBuiltin(spec):
    "(built-in)"，忽略大小写和首尾空白

resolveOnline(spec):
    空值或 "(built-in)" -> 不路由到远程 agent
    精确节点名优先；节点不在线时不继续把同名值当 label
    然后按精确 label 查找第一台在线 agent，跳过 built-in
    在线条件：computer online、channel 非空、node.rootPath 非空
    无匹配 -> 明确错误，不回退 controller
```

项目级和全局候选项均包含节点名及 label；项目级额外提供 `(built-in)`。不过滤离线节点，便于保留和显示旧配置。节点校验接口不向无相应权限的用户泄露节点信息。

### 2. Pipeline 任务级 JobProperty

新增 `PipelineScmAgentNodeProperty`：

- 字段：`String agentNode`；
- 显示名称：`Jenkinsfile Checkout Agent Node`；
- 空白表示继承本插件全局配置；
- `(built-in)` 强制使用 controller；
- 描述符只对 `WorkflowJob` 显示；
- 提供 combobox、`checkMethod="post"`、中英文帮助；
- 对没有 `Item.EXTENDED_READ` 的用户不返回节点候选或节点存在性警告。

该属性只对普通 Pipeline 的 `CpsScmFlowDefinition` 生效。Multibranch 的 `SCMBinder` 不读取它。

### 3. 低优先级注入 CpsFlowFactoryAction2

新增：

- `PipelineScmAgentNodeActionFactory extends TransientBuildActionFactory`；
- `PipelineScmAgentNodeAction implements CpsFlowFactoryAction2`。

工厂仅在以下条件同时满足时注入 action：

- Run 的 parent 是 `WorkflowJob`；
- definition 对应的任务可能使用 Pipeline SCM（工厂无需提前解析 definition，最终由 `create` 校验）；
- 任务值或全局值解析后是非空、非 `(built-in)` 的节点规格。

Action 只保存节点规格字符串，不保存 Node、Computer、Channel 或凭据。

工厂使用较低扩展优先级，使 replay 等已有 `CpsFlowFactoryAction2` 优先被 `CpsScmFlowDefinition` 选中。需要增加 replay 不被本插件抢占的回归验证。

空白或 `(built-in)` 时不注入 action，原生 lightweight/full checkout 行为完全不变。若节点规格非法或离线，仍注入并在真正创建 FlowExecution 时失败，以便构建日志显示明确原因。

### 4. 在 agent 上执行 Jenkinsfile preflight checkout

`PipelineScmAgentNodeAction.create(...)`：

1. 确认 definition 为 `CpsScmFlowDefinition`，取得 `scm`、`scriptPath`、`lightweight`。
2. 通过 `owner.getListener()` 获取构建日志。
3. 重新解析节点；无在线节点时抛出 `AbortException`，包含节点规格。
4. 若原任务启用 lightweight，打印“agent 路由下改用完整 checkout”的日志。
5. 使用 `build.getEnvironment(listener).expand(scriptPath)` 展开路径变量。
6. 通过 `node.getWorkspaceFor((TopLevelItem) build.getParent())` 获取 agent workspace；使用独立的 SCM script 后缀和 `scm.getKey()` 哈希子目录。
7. 使用 `Computer.getWorkspaceList().acquire(dir)` 加锁，并写入 scm-key 标记。
8. 使用 `GenericSCMStep` 执行 checkout，设置 `poll(true)`、`changelog(true)`，launcher 为 `node.createLauncher(listener)`；重试次数和间隔沿用 Jenkins 全局 SCM 配置及 upstream 行为。
9. 在 agent 侧规范化并校验 Jenkinsfile 路径没有逃逸出 checkout 目录，不能在 controller 上用 `new File(remotePath)` 解释 agent 路径。
10. 确认文件存在，通过 `FilePath.readToString()` 读取。
11. 按 `DurabilityHintProvider` / `GlobalDefaultFlowDurabilityLevel` 计算 hint，创建 `CpsFlowExecution`。

upstream 会向 flow start node 添加 `WorkspaceActionImpl`。本插件不通过反射或定制 `CpsFlowExecution` 访问包级字段；首版不添加该起始节点 action。构建日志会打印远程路径，`GenericSCMStep` 的 SCMListener 仍记录 checkout。若验证发现这会影响 workspace 展示之外的关键功能，再单独评估对 workflow-cps 增加最小扩展点。

### 5. 日志

成功路径至少输出：

```text
[pipeline-scm-agent] Using agent <node-name> (configured value: <spec>) to obtain Jenkinsfile.
[pipeline-scm-agent] Lightweight checkout is bypassed for agent-routed Jenkinsfile retrieval.
Checking out <scm-key> into <remote-path> to read <script-path>
```

错误信息明确区分：

- 无在线节点匹配；
- 节点在 checkout 前断开；
- SCM 认证或 checkout 失败；
- Jenkinsfile 不存在；
- Jenkinsfile 路径越界。

任何远程 checkout 错误都不回退 controller。

## 测试与验收

### 单元与 JenkinsRule 测试

- 任务值优先、全局继承、两者为空走 built-in、`(built-in)` 覆盖全局。
- 精确节点名优先，label 跳过离线节点，无匹配返回明确错误。
- 节点候选、配置往返、旧 XML 反序列化和权限行为。
- 空白/`(built-in)` 不注入 action；非法节点规格会注入并在构建时失败。
- 使用 `DumbSlave` + 本地 Git 仓库创建普通 WorkflowJob：
  - 仅全局配置时在 agent checkout 并成功执行 Jenkinsfile；
  - 任务级覆盖全局；
  - 任务级 `(built-in)` 走原生路径；
  - lightweight 开启时仍通过 agent 完整 checkout；
  - Jenkinsfile 内的 `node` / `agent` 行为不变。
- 节点离线、Jenkinsfile 不存在、`../` 路径逃逸、checkout 失败均有清晰错误。
- replay 等已有 flow factory 不被抢占。
- 验证 SCMListener 记录远程 checkout，构建可获得 changelog / polling 所需信息。

### 新旧兼容验证

- legacy：完整测试运行于 Jenkins 2.346.3 + workflow-cps 3536 + JDK 11。
- modern：`compat/modern` 独立测试工程使用 Jenkins 2.554 + JDK 21 + workflow-cps 4275，加载同一个主 HPI，执行关键的 agent checkout 集成测试。
- 构建脚本先运行 legacy 构建测试，再运行 modern 冒烟测试。
- 若同一个 HPI 出现无法用兼容 API 解决的 modern 二进制问题，则改为输出 legacy / modern 两个带 classifier 的 HPI；这是经过验证后才启用的后备方案。

### 真实 Git 手工验收

在测试 Jenkins 中验证：

- controller 无法访问内网 Git、目标 agent 可访问；
- HTTPS 用户名密码 / PAT；
- SSH 私钥、agent 的 `known_hosts` 和 Git 可执行文件；
- 全局、任务覆盖、`(built-in)`；
- 普通 Pipeline 构建、replay、SCM 轮询和 changelog；
- README 明确说明 Multibranch 不受支持，且本插件与 list 插件的全局配置相互独立。

## 交付

- 可直接 `mvn package` 的完整插件源码工程。
- `target/pipeline-scm-agent-node.hpi`。
- README：安装、配置优先级、支持版本、Multibranch 限制、lightweight 行为、与 list 插件配置独立。
- legacy/modern 测试命令和构建说明。
- 不修改现有 list 插件仓库，不修改 workflow-cps。

## 留给实现者的决定

- 具体类方法拆分、异常类型和测试辅助方法。
- 配置标题、帮助和日志的中英文措辞。
- workspace 哈希与后缀实现，只要避免与普通 workspace 冲突且同一 SCM 可复用。
- modern 测试工程使用的 workflow-job / Git 插件具体版本，以与 Jenkins 2.554 和 workflow-cps 4275 兼容为准。
- 是否需要在 UI 中检测并提示当前任务是 Multibranch 分支任务；只要不声称支持即可。
