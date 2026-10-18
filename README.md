# VoiceAssist

Android 本地语音录入壳：WebView 加载原版 Pi Web，在其上叠加语音录入能力。识别使用端侧模型（sherpa-onnx + Qwen3-ASR-0.6B int8），录音、识别与纠错全部在手机本地完成，不上传音频、不依赖在线 ASR 服务。配合本地词库纠错与自动映射学习，专有名词越用越准。

语音入口用于即时口述，识别后直接填入或发送。需要仔细组织的高价值内容在外部编辑好，再复制粘贴进 Pi Web；本产品没有离线批量录入场景，也不承担高价值长内容的创作与暂存。

## 功能

- **两种录音场景**：App 内长按录音只产文字，完成后追加到 Pi Web 输入框，发送由用户在网页里确认；外部语音触发（对讲键 / 数字助理 / 荣耀 AI 键）在识别完成后经 `POST /api/agent/new` 新建 Pi 会话，把转录作为首条消息直接发出并直达新会话。
- **多 Profile**：多个 Pi Web 连接各有独立身份，默认目录、当前目标与网页会话记忆互不混用；进入 App 时当前 Profile 地址无效、连不上或登录失败，自动按保存顺序切换到下一个可用 Profile。
- **端侧识别**：AudioRecord 采集 16kHz 音频，静音 ≥700ms 自动分句（100ms 块 RMS 阈值 0.0035），各段独立解码后以空格连接；段内语音 <200ms 视为噪声丢弃。
- **词库纠错**：词库行支持 `误写=词条` 强制映射（优先级最高）；2–3 字汉字词启用模糊音节匹配（z/zh、c/ch、s/sh、n/l、f/h、l/r 等声母与常见前后鼻音、uan/uang 等），≥4 字按拼音编辑距离 ≤1 纠错。
- **自动学习映射**：只从「注入录音文字 → 网页内手改 → 发送成功」这条链路学习，字符 diff 定位改动、按修改稿分词边界扩展到完整词，同音/近音修改学为通用映射，非同音修改保留所在短句作为字面匹配条件。不弹窗、不做语义理解；高频词不自动学（误纠太多），专有名词请手工登记词库。数据在 `filesDir/learned.json`，设置页可删单项或清空。

助手、App 内录音和 IME 共用本地 `AsrEngine / VoiceEngine`；识别与纠错均在手机运行。

## Profiles 与设置

1. 首次进入设置，新增 Profile，填写名称、Pi Web 地址及密码（无密码可留空）。
2. 创建 Profile 时即可点「从服务器选择目录」：先看最近项目，也可浏览磁盘、进入子目录，然后「使用此目录」。目录选择只读，不创建目录。
3. 默认目录可不设置；读取失败时可重试，或用「手动粘贴 / 编辑路径」。未选择任何项目时，外部录音提示未发送，选择项目后需重新录音。
4. 「保存并使用」完成新增、编辑、删除与切换；权限/输入方式与词库为次级入口。

每个 Profile 有独立身份，即使地址和密码相同也不混用数据。删除 Profile 会删除连接信息和默认目录，不删除服务器会话。切换时销毁旧 WebView、清除应用 WebView Cookie 后重新登录；不是多服务器同时在线。

录音结果只用于当前操作，不在本地保存草稿或异常记录，也没有恢复、补发或待发送队列。App 内识别结果直接交给原网页输入框；页面或 Profile 已变化、输入框不存在或交接失败时直接报错，不跳转或补填到其他会话。文字填入后由网页负责编辑和发送。

外部发送取得有效成功回执后打开新会话；尚未派发或服务器明确拒绝时提示“本次未提交”；响应丢失、代理错误或无法解析时提示“发送结果未确认，请检查原 Profile 的会话列表”。同一次捕获只提交一次，失败不自动重试，结果不阻塞下一次录音或连接设置。

取消、退出或进程中断后不恢复未完成录音，用户需要重新录入。已派发的请求不会因关闭窗口而撤销。升级后启动应用会删除旧版本保存的本地录音草稿，服务器会话不受影响。

## 语音与网页

- 侧栏底部「当前会话」行显示当前会话 ID，点击复制完整 ID；ID 读自页面 URL `?session=`，跟随切换刷新。
- 轻点原输入框打字；长按录音。聊天区右滑打开原侧栏、侧栏内左滑关闭；保留原 Pi Web 输入栏、更多菜单、附件和面板。附件按钮接 Android 系统文件选择器，仅回传所选 content URI。
- 网页有未发送文字或提交进行中时，限制从设置切换或修改当前连接；录音开始时绑定 Profile 和原页面，结果不会填入其他页面。
- `?cwd=` / `?session=` 为语音目标参数；显式新会话覆盖地址中旧 `cwd`/`session`，保留其他选项。

## 服务契约与安全边界

Android 构建只用本仓库源码、模型和 SO，不读取/打包 Pi Web 源码。WebView 加载用户配置的原 Pi Web，无定制前端或代理。

适配以 **Pi Web 0.11.1** 的源码契约为依据：

- 登录：`POST /api/web-auth`。原生连接不跟随重定向；目录读取的 Cookie 仅在独立客户端内存中使用。
- 最近项目：`GET /api/sessions?summary=1`，读取 `sessions[].cwd` 的非空字符串并去重。
- 浏览目录：`GET /api/cwd/browse?path=<编码路径>`，读取 `path`、`parentPath`、`directories:[{name,path}]`、可选 `drives`；无 path 时 Windows 展示磁盘，POSIX 从服务端默认目录开始。不调用会授权文件根的 `POST /api/cwd/validate`，不调用创建目录 API。
- 会话摘要：`/api/sessions/:id?tree=summary&tail=1` 提供 `info.cwd`。
- DOM 选择器：`textarea.chat-input-textarea`、`#session-sidebar`、`.sidebar-open`、`.sidebar-overlay-backdrop`、`.chat-content`。
- 浏览器记忆：document start 阶段将 Pi Web 通过 Storage 使用的 `pi-web:` 键按 Profile 隔离（workspace、tab session、cwd、terminal）；外观等其他键共享。上游改键名或存储机制时需更新适配与测试。

要求 WebView 支持安全消息监听和 document-start 脚本。原生桥仅接受配置 origin 的主 frame，页面代次和连接身份不匹配的回调被拒绝。HTTP 是明文，只适用于可信局域网。

## 边界与限制

- JVM 单测覆盖业务逻辑（单次发送与错误分类、连接身份、Profile 管理、目录契约、分句、纠错与学习规则），不覆盖 Android 落盘、设备 UI 与真实麦克风链路。
- 学习是保守文本规则而非语义判断；响应体/DOM 等上游契约改变时需更新适配。
- 发送丢包、拒绝、响应格式错误由本地 socket 夹具验证；文字交接、页面变更报错和刷新不恢复由 DOM 夹具验证，未做手机端端到端测试。

## 构建与验证

需要 JDK21、Android SDK 35，`local.properties` 配置 `sdk.dir`。在独立目录构建，不在仓库树内跑构建。

ASR 模型不入库，构建前手动放置：下载 sherpa-onnx 发布的 `sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25`，解压到 `app/src/main/assets/`。

```bash
# 在独立构建副本中
./gradlew testDebugUnitTest assembleDebug lintDebug

# 本地 DOM 夹具，不需要设备/服务/凭证
cd tools
npm ci
node profile-overlay.mjs
```

`profile-overlay.mjs` 使用本地 Chrome 与截获请求，覆盖未发送文本阻止切换、在途/迟到提交阻止、同源不同 Profile 的目标与网页记忆隔离、文字只填入原页面、交接失败报错且不恢复。`voice-overlay.mjs` 依赖可登录的 Pi Web 与设备 CDP，通过 `PI_WEB_URL` / `CDP_URL` 配置。
