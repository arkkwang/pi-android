# VoiceAssist

Android 本地语音录入壳，直接打开原版 Pi Web。**当前源码与 Jelly Star 已安装版本均为 0.5.0 / code12。经用户授权覆盖安装，未卸载或清数据。**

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
- 切换时销毁旧 WebView、清除应用 WebView Cookie 后重新登录。不是多服务器同时在线，不承诺后台网页会话持续运行。

## 语音与网页

- 轻点原输入框打字；长按录音。App 内录音完成后追加文字，不自动发送；取消、重复回调与重复追加防护保留。
- 外部系统助手的新录音在已选项目创建会话并发送首句。录音开始时绑定 Profile/目标；切换后完成的录音保留在原 Profile，不发送到新服务器。原 Profile 已被删除或改为新连接时，本次不发送并在录音界面提示。
- 外部发送结果不确定时不自动重发，先查看会话列表。旧存储状态不会自动授权重发。
- 聊天区右滑打开原侧栏、侧栏内左滑关闭；输入、终端与真实横向滚动区域不接管。保留原 Pi Web 输入栏、更多菜单、附件和面板。
- 原附件按钮接 Android 系统文件选择器，仅回传所选 content URI；不新增相机或全盘读取权限。Android 窗口仍使用 `adjustResize`。

助手、App 内录音和 IME 共用本地 `AsrEngine / VoiceEngine`。AudioRecord 采集 16kHz 音频，APK 自带 SenseVoice int8 模型和 sherpa-onnx / ONNX Runtime；识别与词库纠错均在手机运行，不上传音频，不依赖额外 ASR 服务。

## 服务契约与安全边界

Android 构建只用本仓库源码、模型和 SO，不读取/打包 Pi Web 源码。WebView 加载用户配置的原 Pi Web，无定制前端或代理。

适配以 **Pi Web 0.11.1** 的源码契约为依据：

- 登录：`POST /api/web-auth`。原生连接不跟随重定向；目录读取的 Cookie 仅在独立客户端内存中使用，不写进当前网页 Cookie 容器。
- 最近项目：`GET /api/sessions?summary=1`，读取 `sessions[].cwd` 的非空字符串并去重。
- 浏览目录：`GET /api/cwd/browse?path=<编码路径>`，读取 `path`、`parentPath`、`directories:[{name,path}]`、可选 `drives`。无 path 时 Windows 展示磁盘，POSIX 从服务端默认目录开始。
- 目录选择不调用会授权文件根的 `POST /api/cwd/validate`，不调用创建目录 API。原 Pi Web 自身的正常项目选择流程不被改写。
- 语音目标：`?cwd=` / `?session=`，会话摘要 `/api/sessions/:id?tree=summary&tail=1` 提供 `info.cwd`。
- 外部提交：`POST /api/agent/new`，发送 `{cwd,type:"prompt",message}`，检查 `{success:true,sessionId}`。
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

27 个 JVM 测试覆盖原有授权策略、连接身份、实际 SettingsStore 的新增/激活/删除、默认与目标分离、连接变更安全 ID 轮换、旧配置不迁移、录音草稿分域和迟到写入，以及目录 JSON/本地 HTTP 契约与拒绝重定向。Context 用 Mockito 替身、SharedPreferences 用内存实现；不是 Android 落盘/设备 UI 验证。测试依赖 JSON/Mockito 不进入 APK。

`profile-overlay.mjs` 使用本地 Chrome 与截获请求，覆盖未发送文本阻止切换但允许设置、在途/迟到提交阻止、同源不同 Profile 的目标与网页记忆隔离、空 cwd 不发送且保留文字。既有 `voice-overlay.mjs` 仍依赖可登录的 Pi Web 与设备 CDP，可通过 `PI_WEB_URL` / `CDP_URL` 配置；本轮未重跑这项真实页面集成测试。

### 本轮证据与待验

独立验证目录：`D:/workspace/artifacts/voice-assist-v050-check/`

- `verification.log`：JDK21 下 `testDebugUnitTest assembleDebug lintDebug` 成功；27 tests，0 failures；lint 0 errors / 20 warnings（含现有警告及目录错误文案的国际化提示）。
- `profile-overlay.log`：`PROFILE_OVERLAY_PASS`。
- APK：`app/build/outputs/apk/debug/app-debug.apk`（相对于上述验证目录）。
- JUnit XML / lint 报告：`app/build/test-results/testDebugUnitTest/`、`app/build/reports/lint-results-debug.html`。

目录 API 已读源码并通过隔离夹具验证，**未取得真实认证服务的运行证据**。经用户授权以 `adb install -r` 覆盖安装到 Jelly Star，返回 Success；设备包信息确认 0.5.0 / code12，启动后进程存在。设备处于锁屏，未继续原生设置/目录选择的真机操作、真实麦克风或附件验收。未改动 Pi Web 服务。用户原有 `VoiceTiming.kt` 修改保留；旧 `app/build` 未动。
