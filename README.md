# VoiceAssist

Android 本地语音录入壳，直接打开原版 Pi Web。**当前源码与手机安装版本为 0.5.13 / code25（2026-10-14，录音动效裁切修正与本地标点模型；实际录音效果及性能待验）。** 自动学习只学映射，不再分词学词（误纠太多，详见下文学习机制）。

## 录音圆球裁切修正与标点接入（0.5.13，已安装）

- 录音圆球原尺寸 56dp，脉动最大 1.12 倍（62.72dp）；父行原来没有留出放大空间，默认矩形裁切会截掉圆球边缘。助手/快捷键/应用内录音与 IME 布局均改为 72dp 的透明容器居中放置原圆球；按压 ripple 增加显式椭圆 mask，不新增可见外框。系统禁用动画时保留静态录音状态。
- 标点模型已在工作源码接入：复用现有 JNI，CT-Transformer zh/en int8，模型 75,519,198 bytes；词库纠错后仅处理最终文本，首次按需加载、进程内复用，失败保留原文；输出校验只允许插入标点，保留原字符与空白。录音部分文本不跑标点。用户补充表示空格分隔也可接受后曾暂停接入路线，后续明确要求标点模型与图标修复一起安装；本版包含并启用最终文本标点恢复。 停顿检测仍是原 700ms / RMS 0.0035，尚未修改，不宣称已解决空格缺失。
- 隔离构建：`D:/workspace/artifacts/voice-assist-punctuation/build/`，`testDebugUnitTest assembleDebug lintDebug` 成功；122 tests，0 failures/errors；lint 0 errors / 24 warnings。源码与副本逐文件一致。证据 `../ui-build-check.log`。尺寸和 ripple XML 静态核对通过。
- 已经用户明确授权 `adb install -r` 覆盖安装，返回 Success，手机确认 0.5.13 / code25；未卸载或清数据。APK 已复制至 `Z:/Temp/VoiceAssist-0.5.13.apk`，348,699,595 bytes，SHA-256 `091ba6292599406a8997b710499ea09cb74affafc46a171618b83c8e3e83d814`，与安装源文件一致。包内模型大小与 SHA-256 复核通过。证据 `../device-install.log`、`../device-package.txt`、`../upload-check.json`。
- 未主动触发真实录音/发送。后续从手机只读取用户提供的两张截图（18:35:23 / 18:35:28）：前一张圆球完整，后一张放大时上、下、左边被截平，确认原版本存在父容器矩形裁切；证据 `../screenshots/recording-183523.jpg`、`../screenshots/recording-183528.jpg`。修正后真机动效、窄屏及大字号观感、Android 标点 JNI 实际推理与性能均未验证。

## Profile 登录连接超时（0.5.12）

只将 `WebAuthentication` 的连接超时从 8 秒改为 3 秒，读取超时仍为 8 秒；自动回退顺序和登录协议不变。3 秒限制的是建立连接，不是整轮回退或页面渲染的总耗时。

实测旧版一次不可用 Profile 的认证耗时 8006ms；回退后的认证 15ms，网页初始会话数据约 920ms 完成。本次隔离构建 `testDebugUnitTest assembleDebug lintDebug` 成功（`timeout-check.log`），覆盖安装返回 Success，设备确认 0.5.12 / code24，未清数据。新超时真机回退耗时待实测。

## AI 键快捷录音（0.5.11）

在荣耀 AI 键操作列表中选择「Pi 语音 → 开始语音」（不是顶部只打开应用的「选择应用」）。触发后开始录音，屏幕点「结束」识别并沿用外部助手流程新建会话、直接发送；点「取消」不发送。无需默认数字助理角色。首次使用需要麦克风权限。

- 数字助理和 AI 键复用 `ExternalCapturePanel`，共同处理录音、Profile 归属、新建发送及失败恢复；新 Activity 只负责前台入口、权限和生命周期。App 内长按仍只填文字，不增加第三套业务流程。
- 重复触发只前置现有录音窗口，不重启录音。离开前台取消未完成录音；提交后的关闭不撤销请求。窗口重建不自动重录或重发。
- 隔离构建 `D:/workspace/artifacts/voice-assist-ai-key/`：JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功，现有 111 tests / 0 failures / 0 errors，lint 0 errors / 22 warnings。源码副本核对一致，未在仓库构建输出树运行构建。
- `adb install -r` 返回 Success，设备确认 0.5.11 / code23，系统 ShortcutManager 已识别启用的静态快捷方式。未清数据、未改按键配置。**用户已确认选择「开始语音」后 AI 键入口可用；完整真实发送及数字助理抽取后的真机回归未单独验收；现有 JVM 测试不覆盖新 Activity 的权限和生命周期。**

## 0.5.10 行为与验收

独立审查确认：外部助手直接新建发送、App 内录音只填文字的两种场景保持不变；冷启动认证就绪 gate 保留。此次只补齐失败恢复、异步归属和学习来源，不新增自动对账、重试队列或上游定制。

- **外部发送先保留文字，再提交**。每个 Profile 仍只有一个恢复槽；已有待处理录音时先恢复/核对，不能录入新文字静默覆盖。提交进行中再次唤起只显示当前状态，不开启第二笔并行录音提交。
- **发送结果分三类**：有效成功回执 → 清理本笔恢复记录；尚未派发/服务器明确 `prompt_rejected` → 未提交，草稿可恢复；响应丢失、代理错误或无法解析回执 → 未确认，可能已发送。发送前持久记录未确认状态；进程重启不自动重发。
- **未确认不催促重发**：保留原 Profile 的草稿，侧栏提示先检查会话列表。恢复对话框提供“已发送，清除”（只清本地记录）、“未发送，填入”和“稍后核对”；填入仍不自动发送。没有服务端幂等键，不宣称恰好发送一次，也不根据 HTTP 5xx 猜测未执行。
- **未设置目录**：不提交，保存到原 Profile，可在选好项目后从侧栏恢复。没有 Profile 时在录音前引导设置；录音后原连接已删除/改变或本地保存失败，则显示最终文字及显式“复制文字”出口，不存到其他 Profile 或不可见的孤儿槽。
- **关闭不是撤销**：录音期间取消仍取消录音；提交开始后按钮为“关闭”，不声称撤销服务器请求。后台结果仍处理本笔恢复记录并提示；只有原卡片仍有效且原 Profile 仍活跃时自动跳转，不关闭后开的录音、不自动切换 Profile。删除 Profile 明确删除其本地记录，不撤销已经派发的请求，迟到结果不会复活该记录。
- **导航参数**：显式新会话覆盖地址中旧 `cwd`/`session`，保留其他选项；目标和草稿交接均绑定 Profile。
- **学习来源**：只对成功确认的 Pi prompt 学习；失败保留对应来源，成功响应不能清除后来注入的来源；主动清空或切换会话不沿用旧来源，多段录音与原有输入按完整编辑基线对比。背景返回的成功响应允许完成学习，仍受原生桥 origin、连接与页面实例检查。
- 独立审查与修复范围：`AssistantSession`、`CaptureDelivery/CaptureSender`、`DraftStore`、`MainActivity/SessionNavigation`、overlay 与相应回归；ASR 模型、词库学习算法及 Pi Web 服务未改。独立审查者先看原始约定和源码，再对原生与 overlay 最终改动复核：代码和产品闭环无阻塞项。
- **最终验证**：隔离目录 `D:/workspace/artifacts/voice-assist-review-fix/`，源码副本逐文件一致；JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功，102 tests / 0 failures / 0 errors，lint 0 errors / 23 warnings。`node --check` 与 `node tools/profile-overlay.mjs` 通过。证据 `final-check.log`、`overlay-check.log`、`app/build/test-results/testDebugUnitTest/`、`app/build/reports/lint-results-debug.xml`。
- 新增回归覆盖：派发前落盘/失败不提交、响应丢失不隐式重发、明确拒绝与不明响应分流、迟到结果不复活/覆盖记录、跨 Profile 数据归属、查询参数冲突、学习失败重试/迟到三请求交错/清空与同 task 切路由失效/多段手改基线，以及业务确认窗口的切换限制。
- **已安装**：经此前“修改后直接安装”的授权，`adb install -r` 返回 Success；设备确认 0.5.10 / code22，助手服务已绑定。未卸载、未清数据、未改 Pi Web 服务。真机通过已有会话 Intent 验证冷启动、热启动与不匹配 Profile 目标拒绝，CDP 核对实际选中会话与聊天页面；未发送测试消息。证据 `device-navigation.json`、`device-navigation.log`。
- **验证边界**：本版完整“按键录音 → 新建发送”和手机上真实弱网/后台杀进程恢复未重新实测；网络/持久化故障由本地 socket/JVM 夹具验证，学习来源由 Chrome DOM 夹具验证，不冒充手机端端到端验收。学习仍是保守文本规则而非语义判断；响应体/DOM 等上游契约改变时需更新适配。


## 冷启动会话跳转修复（0.5.9 修复版，已安装）

- 问题：外部语音已成功发送，但冷启动打开新建页。`openFrontend` 在登录前就创建 WebView，旧 `onResume` 以对象非空判断就绪，提前消费目标；登录完成后再次加载首页，覆盖会话跳转。
- 修复：`SessionNavigation` 明确区分 WebView 创建与认证完成；仅在登录及 Cookie 安装成功后消费目标。重建页面重置就绪状态，认证失败/重试保留待跳转会话；沿用页面代次检查拒绝旧回调。发送、录音、网页内手改发送学习不变。debug 生命周期日志改用 Info，便于本机设备取证。
- 隔离验证：`D:/workspace/artifacts/voice-assist-navigation-check/`；JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功，82 tests / 0 failures / 0 errors，lint 0 errors / 24 warnings。新增 8 项跳转时序测试；`node tools/profile-overlay.mjs` 通过。
- 已沿用用户授权 `adb install -r` 覆盖安装，未清数据。真机通过 `am start --es voice_target_session <已有会话ID>` 验证 Activity 冷启动和热启动：冷启动日志为 `main.resume → auth.finished → cookies.ready → main.initialLoad <目标>`，不再提前导航。CDP 核对 URL、网页 `pi-web:tab-open-session` 均为目标会话，聊天输入框存在且没有新建页；未发送测试消息。日志：隔离目录 `device-navigation.log`。
- 后续用户已确认“划掉后台 → 实际按键录音 → 松开”的跳转恢复正常；上述机器验证从发送成功后的 Activity Intent 入口开始。

## Profiles 与设置

1. 首次进入设置，新增 Profile，填写名称、Pi Web 地址及密码（无密码可留空）。
2. 在创建 Profile 时即可点「从服务器选择目录」：先看最近项目，也可浏览磁盘、进入子目录或返回上一级，然后「使用此目录」。目录选择只读，不创建目录。
3. 默认目录可不设置；读取失败时可重试，或用「手动粘贴 / 编辑路径」。未选择任何项目时，外部录音仅保留文字并提示选择项目，绝不以空 cwd 自动提交。
4. 保存并使用。侧栏底部只保一行「语音助手设置 · 当前Profile」：设置页集中管理新增、编辑、删除与切换（「保存并使用」），权限/输入方式与词库为次级入口。存在未送达的录音时，侧栏才临时出现「有未发出的录音，点击填入输入框」。

**不迁移旧单连接配置与旧单槽草稿。** 升级到本版后需手动建立 Profile；旧词库、IME、PTT 等非连接功能不因此重置，也不新增热词能力。

每个 Profile 有独立身份，即使地址和密码相同也不混用录音草稿、默认目录、当前目标及网页会话记忆。网页选择项目只更新当前目标，不覆盖显式设置的默认目录。侧栏「有未发出的录音，点击填入输入框」（仅在有草稿时出现）只恢复为编辑文字，不重新授权自动发送。

- 网页有未发送文字或提交进行中时，切换会给出提示并阻止。仍可打开设置、改词库或权限；当前连接的修改/删除及切换在本次设置页中被禁用，处理完成后重新打开设置即可。
- 修改地址或密码会清空编辑器里的默认目录，需重新选择，并分配新的安全作用域，避免沿用旧服务器目标。存在本地录音草稿时先恢复处理，再修改连接。
- 删除 Profile 需确认，会删除连接信息、默认目录及其本地录音草稿，不删除服务器会话。删除当前 Profile 后使用剩余第一个；全部删除后返回配置入口。
- **启动自动回退**：进入 App 时当前 Profile 地址无效、连不上或登录失败，自动按保存顺序试下一个可用的 Profile，选中即成为当前 active（Toast 提示切换）；全部不可用时停在失败页并列出已试完。空默认目录不算不可用。绑定原 Profile 的待跳转会话与草稿不受影响，切回原 Profile 后仍可恢复。
- 切换时销毁旧 WebView、清除应用 WebView Cookie 后重新登录。不是多服务器同时在线，不承诺后台网页会话持续运行。

## 语音与网页

- 侧栏底部"当前会话"行：显示当前会话 ID（截断），点击经 `copySessionId` 桥复制完整 ID 并 toast 确认；无会话时显示"尚未创建"且点击仅提示。ID 读自页面 URL `?session=`，跟随切换刷新；不改动 Pi Web 侧栏列表本身（React 虚拟列表，不注入行内元素）。
- 轻点原输入框打字；长按录音。App 内录音完成后追加文字，不自动发送；取消、重复回调与重复追加防护保留。
- 录音按入口分两种约定场景：**App 内长按录音**只产文字，完成后追加到 Pi Web 输入框，发送永远由用户在网页里显式确认（不变）；**外部语音触发**（对讲键/数字助手）在识别完成后经 `POST /api/agent/new` **新建对话并把转录作为首条消息直接发出**，随后打开 App 直达新会话；提交前保存恢复记录；明确未提交时可恢复草稿，结果未确认时先检查会话列表，不引导立即重发。录音开始时绑定 Profile/目标；切换后完成的录音保留在原 Profile。原 Profile 已被删除或改为新连接、或未设置任何工作目录时，不自动发送，保留转录文字并提示。自动学习链路不受影响：学习仍只来自注入后手改＋网页内发送（见下文）。
- `/api/agent/new` 仅由外部语音触发调用（新建对话并直接发出首条 prompt，返回真实 sessionId 后直达该会话）；其余路径的录音草稿一律只填入输入框，App 不代发。
- 聊天区右滑打开原侧栏、侧栏内左滑关闭；输入、终端与真实横向滚动区域不接管。保留原 Pi Web 输入栏、更多菜单、附件和面板。
- 原附件按钮接 Android 系统文件选择器，仅回传所选 content URI；不新增相机或全盘读取权限。Android 窗口仍使用 `adjustResize`。

助手、App 内录音和 IME 共用本地 `AsrEngine / VoiceEngine`。AudioRecord 采集 16kHz 音频，APK 自带 SenseVoice int8 模型和 sherpa-onnx / ONNX Runtime；识别与词库纠错均在手机运行，不上传音频，不依赖额外 ASR 服务。

0.5.3 语音链路行为（2026-10）:

- **停顿分句**：静音 ≥700ms 切一段（100ms 块 RMS 阈值 0.0035），各段独立解码，段间以单个空格连接；段内语音 <200ms 视为噪声丢弃；全程未切出段时退回整段解码，行为等同不分句。逻辑在 `PauseSplitter`（纯函数，含单测）。
- **词库纠错升级**：词库行支持 `误写=词条` 强制映射（兼容全角＝，ASCII 忽略大小写字面替换，优先级最高）；2..3 字汉字词启用模糊音节匹配（声母 z/zh、c/ch、s/sh、n/l、f/h、l/r，韵母 in/ing、an/ang、en/eng、uan/uang、ian/iang，整词最多 1 个音节模糊）；≥4 字仍按拼音编辑距离 ≤1。
- **自动学习（只学映射，无弹窗）**：overlay 的 fetch 包装器统一识别请求体 `{type:"prompt", message}` 的成功响应，上报 `sent{text, original?}`；若该消息源自注入的录音且文本已被手改，与注入原文做字符 diff，按修改稿的分词边界扩展到完整词。同音判定前先裁掉两侧与原文相同、且落在分词器 OOV 串里的边缘字（词典词边界保留，映射两侧保底 ≥2 字，差异核心不足 2 字时优先带词头），避免改动落在 OOV 串上时把整串当词学成只锁原句的映射（如「上部署→上布暑」裁成「部署→布暑」「我跟张炜说了→我跟张伟说了」裁成「张炜→张伟」）。完整词同音/近音纠错学为通用映射；新英文词、无法确定词边界或非同音修改保留所在短句作为字面匹配条件，不要求目标词已在个人词库。不再分词学词：高频词自动参与纠错误纠太多，专有名词请手工登记到词库。注入≠发送：草稿注入网页不触发学习，发送以网页里成功的 `{type:"prompt"}` POST 为准。数据在 `filesDir/learned.json`（只存映射，旧版学词数据读取时忽略），设置页"自动学习（映射）"可删单项或清空。

## 学习逻辑与历史验证

- 字符 diff 定位改动，保留字符坐标，以修改后词边界投影原文；不再要求两侧 token 数量相同。个人词库只辅助分词，不作为学习资格。同音判定落在裁剪后的差异核心上（见上文自动学习），OOV 串不再整体当词。
- 不产生单字全局映射。不确定修改只在原短句上下文再次出现时应用；这不是模型训练或语义理解，也不承诺所有新词都能准确分词。
- 纯插入、纯删除、仅标点修改不学习。上下文映射要求同句至少两个未改变的文字/数字，前后短句各不超过 80 字符；整段超过 2000 字符不做字符 LCS，以限制内存。缺少上下文的非同音孤立替换暂不生成规则。
- 自动映射按较长上下文优先，一次匹配不级联改写；同一匹配起点手写映射优先。沿用 learned.json 格式和已有设置页删除入口，不清除历史映射；旧错误规则需在设置里删除。
- 隔离验证：`D:/workspace/artifacts/voice-assist-learning-check/`，JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功；70 tests，0 failures / errors，lint 0 errors / 20 warnings。日志 `final-check.log`；单测覆盖词中单字修改、token 数量变化、新词与英文、上下文限制、重复词对齐、插入混合修改及规则重叠。
- 上述学习算法隔离验证当时未安装 APK，后续已随 0.5.9 安装；真机编辑发送学习未单独验收。这里只覆盖现有 Android 学习链路，桌面快捷键、光标填字与剪贴板监听尚未实现。

## 服务契约与安全边界

Android 构建只用本仓库源码、模型和 SO，不读取/打包 Pi Web 源码。WebView 加载用户配置的原 Pi Web，无定制前端或代理。

适配以 **Pi Web 0.11.1** 的源码契约为依据：

- 登录：`POST /api/web-auth`。原生连接不跟随重定向；目录读取的 Cookie 仅在独立客户端内存中使用，不写进当前网页 Cookie 容器。
- 最近项目：`GET /api/sessions?summary=1`，读取 `sessions[].cwd` 的非空字符串并去重。
- 浏览目录：`GET /api/cwd/browse?path=<编码路径>`，读取 `path`、`parentPath`、`directories:[{name,path}]`、可选 `drives`。无 path 时 Windows 展示磁盘，POSIX 从服务端默认目录开始。
- 目录选择不调用会授权文件根的 `POST /api/cwd/validate`，不调用创建目录 API。原 Pi Web 自身的正常项目选择流程不被改写。
- 语音目标：`?cwd=` / `?session=`，会话摘要 `/api/sessions/:id?tree=summary&tail=1` 提供 `info.cwd`。
- DOM：`textarea.chat-input-textarea`、`#session-sidebar`、`.sidebar-open`、`.sidebar-overlay-backdrop`、`.chat-content` 和原侧栏按钮标签。
- 浏览器记忆：在 document start 将 Pi Web 通过 Storage get/set/remove 使用的 `pi-web:` 键按 Profile 隔离，包含 workspace、tab session、cwd、terminal；外观等其他键仍可共享。上游若改键名或存储机制，需要更新适配与测试。

要求 WebView 支持安全消息监听和 document-start 脚本，否则提示更新。原生桥仅接受配置 origin 的主 frame，页面代次和连接身份不匹配的回调被拒绝。HTTP 是明文，只适用于可信局域网。设置页的切换授权取自打开时的网页状态，不宣称覆盖任意上游实现或所有竞态。

## 构建与验证

需要 JDK21、Android SDK35，`local.properties` 配置 `sdk.dir`。原仓库跟踪了大量 `app/build`，**请复制源码、构建配置、wrapper 和模型到独立目录构建，不在当前脏输出树运行构建**。

```bash
# 在独立构建副本中
./gradlew testDebugUnitTest assembleDebug lintDebug

# 本地 DOM 夹具，不需要设备/服务/凭证
cd tools
npm ci
node profile-overlay.mjs
```

历史基础 JVM 测试覆盖草稿无发送授权、连接身份、实际 SettingsStore 的新增/激活/删除、默认与目标分离、连接变更安全 ID 轮换、旧配置不迁移、录音草稿分域和迟到写入，以及目录 JSON/本地 HTTP 契约与拒绝重定向。Context 用 Mockito 替身、SharedPreferences 用内存实现；不是 Android 落盘/设备 UI 验证。测试依赖 JSON/Mockito 不进入 APK。

`profile-overlay.mjs` 使用本地 Chrome 与截获请求，覆盖未发送文本阻止切换但允许设置、在途/迟到提交阻止、同源不同 Profile 的目标与网页记忆隔离、草稿只填入不提交。既有 `voice-overlay.mjs` 仍依赖可登录的 Pi Web 与设备 CDP，可通过 `PI_WEB_URL` / `CDP_URL` 配置；本轮未重跑这项真实页面集成测试。

### 历史 0.5.8 证据与待验

独立验证目录：`D:/workspace/artifacts/voice-assist-v058-check/`

- JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功：53 tests，0 failures；lint 0 errors / 20 warnings（与上轮持平，含现有警告及目录错误文案的国际化提示）。
- `profile-overlay.mjs`：`PROFILE_OVERLAY_PASS`（含输入框提示 SVG 图标与侧栏三行居中后的回归）。
- 0.5.8 / code20 已经用户授权 `adb install -r` 覆盖安装到 Jelly Star（dumpsys 确认 versionName=0.5.8，未卸载或清数据）；安装包同步到 `Z:/tmp/app-debug.apk`。已一并删除真机上 0.5.6 之前的残留存储：旧单连接配置 `voice_assist_settings.xml`（含明文密码）与旧单槽草稿 `voice_pending_draft.xml`；现版 Profile/草稿/词库数据未动。
- 待验：外部助手录音完成后的真实填入路径（依赖真机语音助手触发）与长按提示行新图标的真机观感，由日常使用确认。

目录 API 已读源码并通过隔离夹具验证，**未取得真实认证服务的运行证据**。经用户授权以 `adb install -r` 覆盖安装到 Jelly Star，返回 Success；设备包信息确认 0.5.0 / code12，启动后进程存在。设备处于锁屏，未继续原生设置/目录选择的真机操作、真实麦克风或附件验收。未改动 Pi Web 服务。用户原有 `VoiceTiming.kt` 修改保留；旧 `app/build` 未动。
