# Runtime protocol notes (research log)

> Research notes produced while reverse-engineering the Steam/Linux export and building the web shim. See [ARCHITECTURE.md](ARCHITECTURE.md) for how the finished Android app uses them: the app serves the files from  (loopback) instead of , and maps all FileSystem picker tags to  (). Paths like  refer to the development workspace, not to files shipped in this repository.

# Isle of Reveries —— 运行时逆向与 Android WebView 兼容层笔记

适用版本：Steam appid 3100970，Construct 3 导出，Linux 外壳为 CEF，`exportType = "linux-cef"`。
解包产物：`.ref/reveries-www/`（只读参考）；兼容层：`isle-of-reveries-android/web-shim/`；浏览器验证：`.ref/reveries-test/`。

结论先行：

- 不需要 Steam，也不需要真正的 CEF 外壳。游戏只依赖两个 wrapper 组件：`scirra-file-system` 与 `scirra-steam`；游戏输入走 DOM 侧 Gamepad/Keyboard 插件，不走 wrapper。
- 存档全部通过 `<documents>` 这个内建 picker tag 的 wrapper 文件消息完成；Android 侧把 `<documents>` 映射到应用私有目录即可，游戏不会弹系统目录选择器。
- 触摸输入用"虚拟手柄"最稳：覆盖 `navigator.getGamepads()` 即可，游戏自带 4ms 轮询会自己发现它；合成键盘事件同样有效（必须设置 `which`/`keyCode`）。
- Chromium（SwiftShader）下已实际验证：标题界面 → 文件选择 → 读取真实 1.35 MB 手动存档 → 进入游戏世界 → 移动/跳跃/开菜单；新存档流程也能进入开场对白。

---

## 1. wrapper 协议（linux-cef）

`scripts/main.js`（窗口侧 RuntimeInterface）与原生外壳只有两个入口：

| 方向 | 接口 | 说明 |
|---|---|---|
| 页面 → 宿主 | `window.c3_linux_cef_sendmessage(jsonString)` | 发送一条 JSON 消息 |
| 宿主 → 页面 | `window.c3_linux_cef_set_message_callback(cb)` | main.js 在构造时注册；宿主调用 `cb(jsonString)` |

兼容层在 `web-shim/wrapper.js` 中提供这两个全局函数（如果原生已注入则直接让位）。

### 1.1 启动握手

```text
page -> host : {"type":"wrapper-init"}
host -> page : {"type":"wrapper-init-response","registeredComponentIds":["scirra-file-system","scirra-steam"]}
```

- main.js 在启动运行时**等待** `wrapper-init-response`；不回则游戏永远不会继续。
- `registeredComponentIds` 是字符串数组，会作为 `wrapperComponentIds` 传给 runtime worker，`HasWrapperComponentId(id)` 即判断该数组。只有登记过的 id 才让插件认为 wrapper extension 可用。
- 本游戏实际需要的 id 只有 `scirra-file-system`（FileSystem 插件）和 `scirra-steam`（Steamworks_Ext 插件）。`scirra-gameinput` 只在 `windows-webview2` 下启用，linux-cef 不走它，无需登记；`d3d11-overlay` 是 Steam 插件发出的单向消息，无需登记（单向消息宿主不回复）。
- 响应可带 `runtimeBaseUrl`，不填则使用当前页面 URL 推导（Android 的 `https://appassets.androidplatform.net/` 没问题）。

### 1.2 组件消息（请求/响应）

```text
page -> host:
{"type":"extension-message","componentId":ID,"messageId":MID,"params":[...],"asyncId":N}

host -> page（仅 asyncId !== -1 时回复）:
{"type":"extension-message","componentId":ID,"messageId":MID,"params":{...结果...},"asyncId":N}
```

- runtime 侧 `_OnWrapperExtensionMessage`：`asyncId !== -1` 时用 `params` resolve 挂起的 Promise（`SendWrapperExtensionMessageAsync`）；`asyncId === -1` 时把它当作异步事件派发给 `wrapper-extension:<componentId>` 的消息处理器（Steam 的 overlay 事件走这条）。
- **结果字段名就是 `params`**，它本身是结果对象（如 `{isOk:true, content:"..."}`），不是数组。
- `asyncId === -1` 表示 fire-and-forget，宿主**不得**回复。
- 宿主回复必须回显原始 `asyncId`；失败时也要回复，通常 `{isOk:false}` 即可。

### 1.3 其它页面 → 宿主消息

| type | 触发 | 兼容层处理 |
|---|---|---|
| `set-window-size` / `set-window-position` / `maximize-window` / `minimize-window` / `focus-window` | Browser 插件、启动时 | 忽略（全屏沉浸） |
| `set-fullscreen` | 运行时请求全屏 | 忽略/派发 DOM 事件，可调 `AndroidHost.setFullscreen(bool)` |
| `set-pointer-lock-enabled` | Mouse 插件（linux-cef 用 wrapper polyfill） | 回复 `{"type":"set-pointer-lock-enabled-response","isOk":true,"isEnabled":...}`；不发送鼠标增量 |
| `log-to-console` | 原生侧日志 | 打到 console |
| 未知 type | — | 记日志/派发 DOM 事件，不崩溃 |

宿主还可能发送 `directory-handles`、`fullscreen-change`、`window-maximized/minimized`、`extension-message`（asyncId=-1 的事件）；本游戏未使用 `directory-handles`。

---

## 2. FileSystem 插件（`scirra-file-system`）

### 2.1 何时走 wrapper

`c3runtime.js` 中 FileSystem 实例按以下顺序初始化：

1. `SetWrapperExtensionComponentId("scirra-file-system")`；`_isWrapperExtAvailable = IsWrapperExtensionAvailable()`。
2. DOM 侧 `init` 返回 `{isFSAPISupported: !!window.showSaveFilePicker, additionalPickerTags, builtInPickerTags}`。
   `builtInPickerTags` 固定为（来自 main.js 的 FileSystem/domSide.js）：
   `<app>, <web-resource>, <current-app-data>, <local-app-data>, <roaming-app-data>, <desktop>, <documents>, <downloads>, <pictures>, <profile>, <saved-games>, <screenshots>, <videos>`
3. 若 `exportType === "linux-cef"` 且 wrapper 可用，再发 wrapper 消息 `init`，把返回的 `pickerTags` 按 `\n` 拆开加入自定义 tag 集合。

`_UseWrapperExtension(tag)` 在 linux-cef 下 = `wrapper 可用 && builtInPickerTags.has(tag)`。
**游戏使用的唯一 tag 是 `<documents>`**（c3runtime 生成代码的表达式表可证：`"<documents>"`、`"IsleOfReveries/settings.json"` 等），所以所有文件操作都会走 wrapper；Android WebView 没有 `showSaveFilePicker` 也不影响。

### 2.2 消息契约（wrapper 侧）

参数/结果均由 `c3runtime.js` 的调用点反推，已在真实游戏里验证前四项。

| messageId | params（数组） | 成功结果 |
|---|---|---|
| `init` | `[]` | `{pickerTags:""}`（自定义 tag，`\n` 分隔；无则空串，**不能省略**） |
| `read-file` | `[tag, path, binary]` | `{isOk:true, content}`（文本；binary 时 base64）；文件不存在 `{isOk:false}` |
| `write-file` | `[tag, path, data, binary, append]` | `{isOk:true}`；binary 时 data 为 base64；append 为追加 |
| `create-folder` | `[tag, path]` | `{isOk:true}` |
| `delete-file` | `[tag, path, recursive]` | `{isOk:true}` |
| `list-content` | `[tag, path, recursive]` | `{isOk:true, fileNames:"a\nb", folderNames:"c\nd"}`（相对所列目录的名字，`\n` 分隔） |
| `copy-file` / `move-file` | `[tag, srcPath, destPath]` | `{isOk:true}` |
| `show-folder-picker` | `[tag, mode, id, startIn]` | `{isOk:true, pickedFolderNames:"..."}`（`\n` 分隔） |
| `show-open-file-picker` | `[tag, showAcceptAll, multiple, id, startIn, accept]` | `{isOk:true, pickedFileNames:"..."}` |
| `show-save-file-picker` | `[tag, showAcceptAll, suggestedName, id, startIn, accept]` | `{isOk:true, pickedFileNames:"..."}` |
| `shell-open` / `run-file` | `[tag, path...]` | `{isOk:true}`（Android 上无操作；run-file 返回 false） |

成功/失败会触发 FileSystem 的 `OnFileOperationComplete/Error` 条件，游戏据此判断（例如"存档不存在"）。`list-content` 的调用点存在，但实测流程中游戏使用的是 `settings.json` 里的 `SlotN_Saved` 标志，没有观察到 list 调用。

`params` 里的 `tag` 已被 runtime 转成小写。`path` 是相对 tag 根的路径，如 `IsleOfReveries/settings.json`。

### 2.3 游戏实际读写（实测）

固定路径（`<documents>` 下）：

```text
IsleOfReveries/SystemLoad.json          （空文件，首次运行读取失败后写 ""）
IsleOfReveries/settings.json            （Dictionary JSON，保存设置与槽位元数据）
IsleOfReveries/<Slot>_Manual.json       （手动存档，c3save 格式，约 1.35 MB）
IsleOfReveries/<Slot>_Auto.json         （自动存档）
IsleOfReveries/MultiplayerState.json    （多人状态）
```

**首次运行（无存档）实际顺序**（window 侧 shim 日志）：

1. `init` → `{pickerTags:""}`
2. `read-file ["<documents>","IsleOfReveries/SystemLoad.json",false]` → `isOk:false`
3. `write-file [...,"",false,false]` → `isOk:true`（创建 0 字节 SystemLoad.json，与 PC 上文件一致）
4. `read-file [...,"IsleOfReveries/settings.json",false]` → `isOk:false`
5. 标题界面正常出现（此时不会立即写 settings；默认值在内存里）

**已有 PC 存档（把 `~/Documents/IsleOfReveries/*` 原样放进虚拟 FS）**：

1. `SystemLoad.json` 读到空串（isOk:true），`settings.json` 读到 JSON。
2. 文件选择界面直接显示槽位 1 的 `001` 死亡数、红心，以及 MANUAL/AUTO 的地图名与游玩时间（来自 settings.json 的 `Slot1_MapName_Manual/ManualTime` 等字段）。
3. 选 LOAD → MANUAL 后：`read-file ["<documents>","IsleOfReveries/Slot1_Demo18_Manual.json",false]` → `{isOk:true, content:<1,356,619 字符>}`；同时 `write-file settings.json`。
4. 世界加载成功，角色、HUD、物品栏正常；手柄输入可移动/跳跃/开装备界面。

**结论**：读、写（settings/SystemLoad）已验证；大文件（1.35 MB）读取已验证。`list-content`、`create-folder`、`delete-file`、`copy-file`、`move-file`、binary 读写、picker 系列未在实测流程中被游戏调用，但兼容层按上表完整实现。

关于首次运行控制台里的 `[Construct] Error parsing JSON: Unexpected end of JSON input`：来自把 0 字节的 SystemLoad.json 当 Dictionary JSON 解析，PC 真实存档同样是 0 字节，属既有的无害报错，不是兼容层问题。另一个 404 是 `icons/icon-512.png`（解包目录里没有该文件），无害。

### 2.4 兼容层实现约定（`web-shim/fs.js`）

- 路径归一化：`\` → `/`、去空段/`.`、`..` 在 tag 根内回退，不会越出 tag。
- `write-file` 自动创建父目录；`delete-file` 对不存在路径返回 `isOk:false`；对非空目录且 `recursive=false` 返回 false；`list-content` 对不存在目录返回 false。
- 文件统一存为 `{bin, data}`（文本或 base64），按请求在文本/二进制间转换；append 按字节拼接。
- 后端优先级：
  1. `window.AndroidHost`（同步 JSON 接口，见 §5）；
  2. IndexedDB（`c3shim-fs` / `kv`，桌面浏览器与 WebView 兜底）；
  3. localStorage；4. 内存。
- 测试种子：页面脚本执行前设置 `window.__C3FS_SEED__ = {"<documents>":{"IsleOfReveries/settings.json":"..."}}`，可选 `window.__C3FS_FRESH__ = true` 先清空 IndexedDB。`fs.js` 在首个 FS 消息前完成播种。
- 调试：`window.C3ShimFS.read/write/list/remove/rawList`，以及 `window.__C3_SHIM_LOG__`（每条 wrapper 消息，超长字符串会截断显示）。

---

## 3. Steamworks_Ext 插件（`scirra-steam`）

- `scripts/plugins/Steamworks_Ext/c3runtime/instance.js`：构造时 `wrapperComponentId="scirra-steam"`，若 wrapper 可用则在加载阶段发 `init`，读取 `result.isAvailable`；为 false 时不再做任何 Steam 调用。
- 之后每 tick（以及加载期间每 20ms）单向发送 `run-callbacks`；还会单向发 `d3d11-overlay/tick`。这些 `asyncId === -1`，宿主不回复。
- 最小桩（`web-shim/steam.js`）：`init` → `{isAvailable:false, ...}`；`run-callbacks` 直接忽略；`find-leaderboard` 等返回 `{isOk:false}`。
- 游戏事件代码没有引用 Steamworks 对象（data.json 只有插件声明与实例，没有对它的 ACE 调用），**不需要 Steam 也能完整运行**。实测用桩可正常进游戏。

---

## 4. 输入

### 4.1 游戏使用的输入插件

data.json 的插件列表包含：Keyboard、Mouse、Gamepad（另外还有 LocalStorage、Browser、FileSystem、Steamworks_Ext、Multiplayer、Tilemap、Tilemap 等）。
- 菜单/角色控制主要用 **Gamepad**（`IsButtonDown`、`OnButtonDown`、`CompareAxis`、`Axis` 等）和 **Keyboard**（按 `which`/keyCode 判断）。
- 游戏用 Gamepad 轴 0/1 做移动（`CompareAxis`，死区 25），按键号来自 settings。

### 4.2 默认映射（data.json 变量默认值 / 用户 settings.json）

| 动作 | 手柄按钮 | 键盘 keyCode（默认） |
|---|---|---|
| A（确认/交互/攻击） | 0 | 69 = E |
| B | 1 | 74 = J |
| X | 2 | 75 = K |
| Y | 3 | 76 = L |
| Fairy | 4 | 81 = Q |
| Jump | 5 | 32 = Space |
| Start | 9 | 13 = Enter |
| Select | 8 | 9 = Tab |
| 移动 | 轴 0/1（左摇杆） | Keyboard_Up/Down/Left/Right：默认 87/83/65/68 = W/S/A/D（`Keyboard_WASD=true`）；另有 `Keyboard_WASD` 开关与 `Keyboard_Arrows` 选项；用户现有 settings.json 里 `Keyboard_WASD=0`（很可能表示方向键），具体以游戏内控件菜单为准 |

手柄索引来自 settings `GamepadIndex_1`（默认 0）。`GamepadIndex_1 = -1` 表示未选。

### 4.3 输入注入原理（已验证）

- **虚拟手柄（推荐）**：main.js 的 gamepad DOM handler 在收到运行时 `ready` 后枚举 `navigator.getGamepads()` 并每 4ms 轮询，通过 `input-update` 消息把 `{index,id,buttons,axes}` 发给 runtime；runtime 收到 `input-update` 时若该 index 尚未登记会**自动登记**（等同 gamepad-connected）。因此只需在 main.js 之前覆盖 `navigator.getGamepads()` 返回一个虚拟 pad：
  `{index:0,id:"Virtual Gamepad (Isle of Reveries)",connected:true,mapping:"standard",axes:[x,y,0,0],buttons:[17 个 {pressed,value,touched}]}`。
  不需要真实的 `gamepadconnected` 事件（`web-shim/input.js` 仍提供 `connect()/disconnect()` 以备重枚举）。
  实测：虚拟手柄 Start 打开文件选择；A 选槽/确认；左摇杆右推角色右移；Jump 起跳；Start 打开 EQUIP 物品栏。
- **合成键盘（备用）**：main.js 监听 window `keydown/keyup`，把 `{key, code, which, ...}` 发给 runtime；Keyboard 插件用 `which`（keyCode）触发 `IsKeyDown/OnKey`。Chromium 中 `new KeyboardEvent` 的 init 字典不认 `which`，必须用 `Object.defineProperty(evt,'which',{get:()=>code})`（`keyCode` 同理），再 `window.dispatchEvent`。`web-shim/input.js` 的 `C3VirtualKeyboard.tap(keyCode)` 已按此实现。
  实测：标题界面 `tap(13)`（Enter）打开文件选择；`tap(69)`（E）打开 NEW/BACK 子菜单。
- **菜单时序**：界面切换（淡入淡出/加载）期间会丢弃输入。标题出现后建议等 1–2s 再按 Start，Start 后等 2–4s 再按 A。测试脚本用截图检测标题（左右边缘橙色像素）后开始输入。
- 触摸层建议：隐藏原生按钮 → 写 `AndroidHost.inputState()`（位掩码 + 轴值）→ `android-bridge.js` 每帧同步到 `C3VirtualGamepad`；无需合成键盘。android-bridge.js 的位定义：bit0 A,1 B,2 X,3 Y,4 Fairy,5 Jump,6 LT,7 RT,8 Select,9 Start,10 L3,11 R3,12–15 方向键,16 Home；`{"b":mask,"ax":-1..1,"ay":-1..1}`。

---

## 5. Android 桥接 API 清单

WebView 侧在页面脚本前注入 `AndroidHost`（`addJavascriptInterface`），全部为**同步**方法：

文件系统（返回 JSON 字符串；`binary` 时 data/content 为 base64；`tag` 为小写字符串如 `<documents>`；`path` 相对 tag 根，已去除 `..` 越界）：

```kotlin
fun fsRead(tag: String, path: String, binary: Boolean): String            // {"ok":true,"content":"..."} | {"ok":false}
fun fsWrite(tag: String, path: String, data: String, binary: Boolean, append: Boolean): String // {"ok":true} | {"ok":false}
fun fsCreateFolder(tag: String, path: String): String                    // {"ok":true}
fun fsDelete(tag: String, path: String, recursive: Boolean): String      // {"ok":true}
fun fsList(tag: String, path: String, recursive: Boolean): String        // {"ok":true,"files":["a"],"folders":["b"]}
fun fsMove(tag: String, src: String, dest: String): String               // 可选，缺失时 JS 递归复制+删除
fun fsCopy(tag: String, src: String, dest: String): String               // 可选
fun fsClear(): String                                                    // 可选，测试用
```

- 建议 tag → 私有根目录映射：`<documents>` → `filesDir/documents/`（或直接 `filesDir/`，但文件系统里会再出现 `IsleOfReveries/` 这一层，见下）；`<app>`/`<current-app-data>` → `filesDir/`；`<local-app-data>`/`<profile>` → `filesDir/`；其余 `<downloads>`/`<pictures>` 等也指向私有子目录。**不要**使用真实 `/sdcard/Documents`，避免 Scoped Storage 权限；游戏只用 `<documents>`。
- 实际落盘示例（当前实现按 tag 根 + path）：`<documents>` 根 = `filesDir/` 时，存档在 `filesDir/IsleOfReveries/settings.json`；把 PC 的 `Documents/IsleOfReveries/*` 复制到该目录即可继承存档。启动器的导入/导出就是在这个目录与用户选择的文件之间拷贝。
- `fsWrite` 必须自动创建父目录；`fsRead` 对不存在文件返回 `{"ok":false}`（游戏靠它判断首次运行）；`fsList` 返回该层级的**名字**（不带父路径），目录不存在返回 `{"ok":false}`。
- `fsRead/fsWrite` 处理大文件（≥1.35 MB）时注意不要在主线程卡太久；JS 侧是同步调用，建议 Android 端直接 InputStream/OutputStream 读写。

其它可选桥接：
- `inputState(): String` → `{"b":bitmask,"ax":<float>,"ay":<float>}`（android-bridge.js 每帧轮询；不实现也不会报错，只是没有触摸手柄）。
- `setFullscreen(boolean)`、`shellOpen(tag,path)`、`runFile(tag,path)`、`log(msg)`（可选，均做存在性判断）。

WebView 侧顺序：加载 `web-shim/wrapper.js → fs.js → steam.js → input.js → android-bridge.js`（都是普通经典脚本，必须在 `scripts/main.js` 模块之前）。index.html 在 `scripts/main.js` 前插入这些标签即可；Android 资源可由 `https://appassets.androidplatform.net/` 提供，`data.json`、`scripts/`、`images/`、`media/` 等全部从解包 www 原样提供（不需要改 data.json 或 c3runtime.js）。

---

## 6. 浏览器验证环境与结果

目录 `.ref/reveries-test/`：
- `tools/server.py`：静态服务器（127.0.0.1:8787，带 Range、no-store）。
- `tools/prepare.py`：把 `web-shim/*.js` 复制到 `www/web-shim/` 并在 `www/index.html` 注入 `<script>`（每次改动 shim 后先运行）。
- `tools/probe1.py`：首轮加载探针（WebGL 初始化、标题）。
- `tools/explore1.py` / `play1.py` / `play2.py` / `play3.py` / `play4.py` / `play5.py`：从标题用虚拟手柄进入新游戏的迭代过程（记录了菜单时序、开场对白很长）。
- `tools/loadgame.py` / `loadgame2.py`：**主验证**——注入真实 PC 存档，完整走 LOAD → MANUAL → 进入游戏。
- `tools/pause1.py`：进入游戏后按 Start 打开装备界面。
- `tools/keyboard1.py`：合成键盘 Enter/E 验证。
- `saves/`：从 `~/Documents/IsleOfReveries/` 复制的真实存档（测试种子用，不写回原目录）。
- `shots/`：所有截图与日志。

复现：
```bash
python3 .ref/reveries-test/tools/server.py 8787 &   # 或后台 job
python3 .ref/reveries-test/tools/prepare.py
python3 .ref/reveries-test/tools/loadgame2.py   # 真实存档 → 游戏
python3 .ref/reveries-test/tools/pause1.py      # Start → EQUIP
python3 .ref/reveries-test/tools/keyboard1.py   # 合成键盘
```
CHROMIUM：`~/.cache/ms-playwright/chromium-1200/chrome-linux64/chrome`，参数
`--no-sandbox --use-gl=angle --use-angle=swiftshader --enable-unsafe-swiftshader --autoplay-policy=no-user-gesture-required --disable-dev-shm-usage`；Playwright（Python 1.66.1）通过 `executable_path` 使用该 Chromium。

关键截图（`.ref/reveries-test/shots/`）：
- `probe1_3.png`：标题界面（无存档，首次运行）。
- `e1_03_after_a.png`：虚拟手柄 Start→A 打开 NEW/BACK（新游戏）。
- `p4_08_advance.png` / `p4_12_advance.png`：新游戏开场对白/插画（A 推进）。
- `lg2_01_slots.png`：真实 settings 驱动的槽位预览（001 死亡数、红心）。
- `lg2_02_submenu.png`：LOAD/NEW/BACK。
- `lg2_03_load_choice.png`：MANUAL/AUTO + Pilgrim's Sanctum + 游玩时间。
- `lg2_04_after_pick.png`：读取 1.35 MB 存档后的游戏世界（HUD、物品栏）。
- `lg2_06_right.png`：左摇杆向右，角色右移；`lg2_07_jump.png`：跳跃。
- `pz_01_pause.png`：游戏中按 Start 打开的 EQUIP 物品栏；`pz_02_down.png`：摇杆下移光标。
- `kb_01_after_enter.png` / `kb_03_after_e.png`：合成键盘 Enter/E 生效。

其它观察：
- 标题在 SwiftShader 下约 14–16s 出现；从 LOAD 确认到世界出现约 3s。真机应更快。
- 首次运行会写 `SystemLoad.json`（空），不会写 settings；设置改变或加载存档时会写 settings.json（实测 `write-file` 返回 isOk:true）。
- 游戏 raw 消息：`set-window-size`、`maximize-window`、`set-fullscreen`；均无需动作。
- `Dictionary.JSONLoad` 对空 SystemLoad 的报错 + `icons/icon-512.png` 404 是仅有的 console 噪音，不影响流程。

---

## 7. 未解决 / 待后续验证

1. **游戏内保存动作**：仅在菜单/加载流程观察到 `write-file settings.json` 与 `SystemLoad.json`；尚未触发"手动存档/自动存档"写入（1.35 MB 的 `<Slot>_Manual.json` / `_Auto.json` 由游戏在某保存点/切图/计时器触发）。FS 写路径已由 settings 写入证明可用，大文件写入机制相同，但没在游戏内端到端看到 `_Auto/_Manual` 的 `write-file`；建议后续在真机跑一段流程或找存档点验证并检查文件增长。
2. `list-content` / `create-folder` / `delete-file` / `copy-file` / `move-file` / binary / picker 消息：游戏在已走流程中未调用；shim 按协议实现，但未在游戏事件层验证。`delete` 不存在返回 false、`list` 不存在目录返回 false 的假设若与原生有差异，可能需要微调（目前首次运行/读档流程均正常）。
3. 暂停/退出/保存菜单：Start 打开的是 EQUIP 物品栏，不是带 Save/Quit 的传统暂停菜单；Esc、Select 及物品栏底部图标（手柄、地图、软盘、房子、退出）的完整导航未逐项确认。Select 是否打开地图/其他面板未知。
4. 音频：未做听感验证（测试用 `--autoplay-policy=no-user-gesture-required`）；Android WebView 上首次触摸/按键前音频可能被挂起，main.js 已有"首次 pointer/key 事件后恢复待播放媒体"逻辑，需真机确认首次触摸是否足够解锁。
5. 性能/发热：只测了 SwiftShader 软件 WebGL；未在真机 GPU 上测帧率；标题 14–16s 的耗时主要来自软件渲染与资源加载。
6. 手柄索引冲突：虚拟 pad 固定 index 0；若 Android 上接真实手柄且用户 settings 里 `GamepadIndex_1` 不是 0，行为需确认（当前 `navigator.getGamepads` 被完全替换，真实手柄不可见）。多人模式（`wss://multiplayer.construct.net`）未测试，可能需要网络。
7. 键盘移动键：`Keyboard_WASD` 标志与 `Keyboard_Up/Down/Left/Right` 的联动（WASD vs 方向键）未逐项确认；菜单用 Enter/E 已验证。触摸层以虚拟手柄为准，不依赖这条。
8. Pointer lock：Mouse 插件在 linux-cef 走 wrapper polyfill，我们回复 `isOk:true` 但不产生 `pointer-lock-movement`；若游戏有依赖鼠标锁定/鼠标移动的界面（本作核心是手柄/键盘），需要另加触摸→鼠标增量映射。
9. 未改动 Steam 安装目录；所有测试产物在 `.ref/reveries-test/`，真实存档副本在 `.ref/reveries-test/saves/`，没有写回 `~/Documents/IsleOfReveries/`。
