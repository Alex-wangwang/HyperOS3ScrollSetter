# HyperOS 3/4 Scroll Setter

[**中文**](#chinese) | [**English**](#english)

<a name="chinese"></a>

# 澎湃OS 3/4 随屏滚动壁纸设置器

### 让澎湃OS 3/4 重新支持随屏滚动壁纸

澎湃OS 3 从官方壁纸设置界面中移除了随屏滚动功能，并在软件层面强制关闭普通壁纸的随屏滚动。

**澎湃OS 3/4 随屏滚动壁纸设置器**通过绕过这些限制，让小米澎湃OS设备重新使用随屏滚动壁纸。

**系统要求**　澎湃 OS 3 或 4，基于 Android 15（API 35）或更高版本。

**[下载个人 fork 最新正式版](https://github.com/Alex-wangwang/HyperOS3ScrollSetter/releases/latest)**　此版本基于 [BlizzardAn225 的原项目](https://github.com/BlizzardAn225/HyperOS3ScrollSetter)，由 Alex-wangwang 独立签名发布。请在发布页下载以 `_release.apk` 结尾的安装包。

当前正式版 **v1.10.2**：新增暂存区隐私保护与默认解锁方式设置，顶部状态卡统一使用应用主题配色。

**升级与暂存图片**　同一签名的新版本可以覆盖安装。上游版、本地 Debug 版和本 fork 的 Release 版使用相同包名，签名可能不同。若系统提示签名冲突，请保留已安装的版本，先确认原图仍在或已另行备份。卸载或清除数据会删除全部暂存副本。

### 功能

- 重新启用澎湃OS 3/4 壁纸的随屏滚动功能
- 支持 **Root** 和 **Shizuku** 两种模式
- 针对澎湃OS 3、澎湃OS 4 分别进行适配
- 绕过「锁屏编辑」的壁纸裁切
- 支持桌面与锁屏壁纸同步滚动
- APP 内一键重启「壁纸」
- 禁止/对抗系统自动压暗壁纸（默认开启，无需手动开关）
- 分别为浅色模式、深色模式设置单独的壁纸（仅Root）
- 设置桌面与锁屏壁纸效果，支持磨砂（实时生效；免Root 也可设置，动画取决于模块档位）
- 自定义磨砂/模糊/透镜半径（高级设置，仅Root）
- 默认/增强/强制三档模式，保证澎湃OS4 设备的壁纸效果与动画（仅Root）
- 设置超规格视频壁纸（仅Root）
- 单壁纸 / 双壁纸两种设置方式，支持「同时设置桌面+锁屏」一键合并写入（仅Root）
- 修复全屏息屏显示切换时壁纸跳回主屏幕位置（仅Root，作用域需勾选“系统界面”）
- 主题商店设置壁纸同样保持随屏滚动
- 显示当前实际工作状态（宿主系统版本 / 效果档位）；顶部状态卡随应用主题、系统动态取色和深浅色模式调整，文字与图标区分 LSPosed、Shizuku 和未激活
- 暂存区可使用 6 位密码及系统强生物识别保护，可选择指纹 / 生物识别优先或密码优先

### 使用方法

#### 选择壁纸与暂存区

1. 在「选择壁纸」卡片中，点第一行的图库名称即可选图，下方是「暂存区」。有预览时，第一行变为左侧「重新选择」和右侧「清空」。点「重新选择」仍会打开当前默认图库。
2. **长按图库名称或「重新选择」**可更换默认图库。设置在重启后保留，只对壁纸设置器生效。首次使用时优先选择已安装的 Fossify 图库。若按钮显示「选择图库」，点按即可选择应用。
   - 认准 Fossify 的包名 `org.fossify.gallery`。若已安装但列表里没有它，可点弹窗底部的「选用并打开 Fossify」。成功后会设为默认图库，切换到其他图库后仍会保留这个入口。首次尝试失败会保留原选择。
3. 图库仅用于选图。在 Fossify 中可点右上角菜单的「临时显示隐藏项目」查看隐藏相册。其他图库可用的相册和多选功能取决于该应用及系统。
   - 如需从文件选图，长按同一按钮后点「系统选择器」，本次选择不会更改默认图库。部分设备会显示「安全访问」或照片选择器。模块激活时，可从这里单独选择一个视频，视频不进入暂存区。
4. 选中的图片会自动复制到应用私有暂存区。单选一张或点暂存区里的缩略图后，模块状态下方会显示图片预览，可调整裁剪框和比例。多选时先打开暂存区，点一张图片再微调。
5. 以后可点「暂存区」再次使用。相同内容只保留一份，重启应用后仍可使用。副本会占用本机空间，清除应用数据或卸载会移除全部副本。
6. 在暂存区点缩略图右上角的 × 并确认可移除一张。要移除全部，点「一键清空」，核对张数后点「清空暂存区」。两种操作都只删除暂存副本，保留原图、当前预览和已设置的壁纸。
7. 未选壁纸时，预览区和裁剪工具会收起。主界面的「清空」只清除当前预览，第一行恢复为图库名称。双壁纸模式下，清空一边会保留另一边的预览。暂存区中的图片也会保留。

#### 暂存区隐私保护

首次打开暂存区，可设置并再次确认 6 位数字密码，也可「暂时跳过」，以后从暂存区底部的「暂存区隐私」开启。设置密码后，可再选择开启系统指纹或其他强生物识别；只有通过一次系统验证才会启用。设备没有可用的强生物识别时，仍可使用密码。

开启生物识别后，默认在进入暂存区时直接调起系统指纹 / 生物识别，不先显示密码框。已开启生物识别的旧版设置升级后也采用此行为。可在「暂存区隐私 → 默认解锁方式」选择「指纹 / 生物识别优先」或「密码优先」，保存后下次打开生效，重开应用后仍保留。生物识别不可用、取消或返回错误时，直接回到密码输入；密码框中仍可手动切换生物识别。

手动打开和多选图片后自动打开暂存区都需要验证；验证成功前不会创建缩略图网格。每次重新打开都需验证，退到后台会关闭暂存区，旋转屏幕等界面重建后也会重新验证。暂存区、验证及管理弹窗禁止系统截图和录屏捕获。连续输错 5 次密码需等待 30 秒，重开应用不会重置等待。

在「暂存区隐私」可更换密码、管理生物识别或关闭保护，这些修改需要重新验证。忘记密码时，可用已启用的生物识别解锁后更换；没有可用的验证方式时无法访问暂存区，没有免验证重置入口。请记住密码。关闭保护不会删除任何图片。

隐私设置与随机盐、密码派生校验值只保存在不参与备份的应用私有目录，不保存明文密码。**这是暂存区入口保护，图片副本并未加密；主界面已选预览、原图和已设置的壁纸不在保护范围内。**本功能自 v1.10.2 起提供，不需要图库全量读取权限，Root 和 Shizuku 的壁纸设置方式不变。

#### Shizuku / 免 Root

1. 启动 Shizuku，并授予本应用所需权限；
2. 从系统选择器、图库或暂存区选择图片；
3. 设置壁纸；
4. 在应用中开启「随屏滚动」。

澎湃OS 4 平板需要在「宿主设备」中选择正确的设备类型和屏幕分辨率。可选 `3200×2136` 预设，也可按桌面方向输入自定义宽高，重新打开应用时会恢复已保存的数值。

壁纸效果卡片在免Root 下同样显示并可设置效果；三档模式、高级设置、单/双壁纸为模块（Root）功能——模块未激活时档位锁定「默认」、高级设置隐藏、状态固定显示「当前工作在 默认」。

#### Root

1. 激活模块，确认作用域全部勾选（平板可不勾选系统界面）；
2. 重启设备；
3. 使用本应用或系统原有方式设置桌面/锁屏壁纸；
4. 在「壁纸效果」卡片选择效果类型与默认/增强/强制档位（效果实时生效；切换档位后需点击「重启壁纸」）；
5. 双深浅壁纸：在应用壁纸卡选择「双壁纸」，分别为浅色/深色模式选图，可一键「同时设置浅色/深色桌面+锁屏壁纸」；
6. 壁纸防压暗 1.10.0 起默认开启，无需手动设置。
7. 如需微调磨砂/模糊/透镜半径：在磨砂下方展开「高级设置」，填写数值（留空恢复默认）并保存，然后重新点一次「设置桌面/锁屏壁纸效果」。
   > 如果重启设备后进入桌面时壁纸短暂黑屏，可以在系统设置中手动结束一次「壁纸」APP进程。

### 兼容性

| 模式 | 设备 | 状态 |
| :--- | :--- | :--- |
| **Root** | 小米 17 Ultra、小米平板 8 Pro | ✅ 已测试 |
| **Shizuku** | 小米 17 Ultra、小米平板 8 Pro | ✅ 已测试 |
| **Root** | 其他澎湃OS 3/4 小米设备 | 理论上可行 |
| **Shizuku** | 其他澎湃OS 3/4 小米设备 | 理论上可行，重启后需要重新开启随屏滚动 |

其他澎湃OS 3/4 设备也可能正常工作，但实际兼容性取决于具体系统版本及壁纸引擎实现。

### 从源码构建

```bash
git clone https://github.com/Alex-wangwang/HyperOS3ScrollSetter.git
cd HyperOS3ScrollSetter
# 在 Android Studio 中打开并构建
```

### 许可证

[GPL-3.0](LICENSE)

### 免责声明

随屏滚动壁纸已经不再受到澎湃OS官方支持，使用时若出现异常，请关闭模块的部分作用域（可能需要重启手机）再试，若确认是模块导致的bug，或与系统级功能不兼容的情况，请提交issue，具体描述复现步骤。

使用本项目产生的任何问题由用户自行承担。


---

<a name="english"></a>

### Make HyperOS 3/4 Support Scrolling Wallpapers Again

HyperOS 3 removed scrolling wallpapers from the official wallpaper-setting UI and forcibly disables scrolling for normal wallpapers at the software level.

**HyperOS 3/4 Scroll Setter** bypasses these restrictions and allows Xiaomi HyperOS devices to use scrolling wallpapers again.

**Requires HyperOS 3 or 4 based on Android 15 (API 35) or later.**

**[Download this fork’s latest stable release](https://github.com/Alex-wangwang/HyperOS3ScrollSetter/releases/latest)**

Alex-wangwang signs and publishes these builds independently of [BlizzardAn225’s original project](https://github.com/BlizzardAn225/HyperOS3ScrollSetter). Download the file ending in `_release.apk` from the release page.

The current stable release is **v1.10.2**, adding staging privacy protection, a default unlock method preference and theme colors for the top status card.

**Updates and staged images**

You can install a newer build over an existing one with the same signature. Upstream builds, local debug builds and this fork’s release builds share a package name but may use different signing keys. If Android reports a signature conflict, keep the installed app and check that you still have the original images or a separate backup. Uninstalling or clearing app data deletes all staged copies.

### Features

- Re-enable scrolling wallpapers on HyperOS 3/4
- Support both **Root** and **Shizuku** modes
- Provide separate adaptations for HyperOS 3 and HyperOS 4
- Bypass wallpaper cropping in the Lock Screen Editor
- Support synchronized scrolling for home-screen and lock-screen wallpapers
- Restart the Wallpaper app in one tap
- Disable/counter automatic wallpaper darkening by the system (enabled by default; no manual switch required)
- Set separate wallpapers for light mode and dark mode (Root only)
- Set home-screen and lock-screen wallpaper effects, with frosted glass support (effective immediately; settable without Root too, animations depend on the module mode)
- Custom frosted/blur/lens radii (Advanced settings, Root only)
- Default/Enhanced/Force three-level modes to ensure wallpaper effects and animations on HyperOS 4 devices (Root only)
- Set ultra-spec video wallpapers (Root only)
- Single / Dual wallpaper modes, with one-tap merged writing for "home + lock screen" (Root only)
- Fix wallpapers jumping back to the home-screen position during full-screen AOD transitions (Root only; scope must include "System UI")
- Wallpapers set from the theme store also keep scrolling
- Show the actual working state (host system version / effect mode); the top status card adapts to the app theme, system dynamic colors and light/dark mode, with text and icons distinguishing LSPosed, Shizuku and inactive states
- Protect the staging area with a six-digit PIN and system strong biometrics, with a choice of biometric-first or PIN-first entry

### Usage

#### Picking and reusing wallpapers

1. In the **选择壁纸** (Select wallpaper) card, tap the gallery name above **暂存区** (staging area) to pick an image. Once a preview appears, the top row shows **重新选择** (Reselect) on the left and **清空** (Clear) on the right. Reselect opens your current default gallery.
2. **Long-press the gallery name or 重新选择** to change your default gallery. This preference survives restarts and applies only to Wallpaper Setter. The app prefers Fossify Gallery on first use if available. If the button says **选择图库** (Choose gallery), tap it to pick an app.
   - Look for `org.fossify.gallery`. If you have Fossify installed but it is missing from the list, tap **选用并打开 Fossify** (Use and open Fossify) at the bottom of the dialog. Once Fossify opens, the app sets it as your default and remembers the entry even if you later choose another gallery. If the first attempt fails, your previous default stays selected.
3. The gallery accepts images only. In Fossify Gallery, use the top-right menu to temporarily show hidden items. Other galleries may differ in which albums they show and whether they support multiple selection.
   - To browse files, long-press the same button and tap **系统选择器** (System picker). This keeps your default gallery unchanged. Some devices show a privacy prompt or photo picker. With the module active, you can also select a single video here. Videos are never staged.
4. The app saves private copies. Pick one image or tap a staged thumbnail to see the preview below the module status and adjust the crop area and aspect ratio. If you pick several images, the staging area opens first so you can choose one to edit.
5. Reopen **暂存区** to reuse images across app restarts. Identical files share a single copy. Copies use device storage and are removed when you clear app data or uninstall the app.
6. In the staging area, tap × on a thumbnail and confirm to remove one copy. To remove all copies, tap **一键清空**, check the count and confirm with **清空暂存区**. Both actions keep the originals, the current preview and the applied wallpaper intact.
7. The preview and crop tools stay hidden when nothing is selected. On the main screen, **清空** clears only the current preview and brings back the gallery name. In dual wallpaper mode, clearing the light or dark preview preserves the other one. Staged images remain available.

#### Staging privacy protection

The first time you open the staging area, you can enter and confirm a six-digit PIN or choose **暂时跳过** (Skip for now). Enable it later using **暂存区隐私** (Staging privacy) at the bottom of the staging area. After setting a PIN, you can optionally enable the system fingerprint sensor or another strong biometric. Enabling it requires a successful system verification. The PIN remains available when strong biometrics are unavailable.

After biometrics are enabled, opening the staging area starts system biometric verification directly, without showing the PIN dialog first. Existing biometric-enabled settings adopt this behavior on upgrade. Under **暂存区隐私 → 默认解锁方式** (Staging privacy → Default unlock method), choose biometric first or PIN first. The saved choice applies on the next entry and survives app restarts. If biometrics are unavailable, cancelled or return an error, the PIN dialog opens directly. You can still start biometric verification manually from the PIN dialog.

Both manual entry and automatic entry after importing multiple images require verification. The thumbnail grid is created only after verification succeeds. Each reopening requires verification; moving the app to the background closes the staging area, and activity recreation, including rotation, requires verification again. The staging area and its verification and management dialogs block system screenshots and screen recording. Five incorrect PIN attempts trigger a 30-second delay that survives app restarts.

Use Staging privacy to change the PIN, manage biometrics or disable protection. These changes require verification again. If you forget the PIN, you can use previously enabled biometrics to unlock and change it. Without an available verification method, the staging area cannot be opened; there is no reset that skips verification. Remember your PIN. Disabling protection does not delete images.

Privacy preferences, a random salt and the derived PIN verifier are stored only in private app storage excluded from backups. The app does not store the PIN in plaintext. **This protects entry to the staging area; it does not encrypt image copies or hide the current main-screen preview, original images or applied wallpapers.** Available since v1.10.2, this feature does not require full-library media access, and the Root and Shizuku wallpaper workflows remain the same.

#### Shizuku / No Root

1. Start Shizuku and grant the app the required permission;
2. Select an image from the system picker, a gallery, or the staging area.
3. Set the wallpaper;
4. Enable **Scrolling Wallpaper** in the app.

For HyperOS 4 tablets, select the device type and screen resolution under **Host Device**. Use the `3200×2136` preset or enter the width and height in your home screen’s orientation. The app restores your custom values when you reopen it.

The effects card is also displayed in no-root mode and effects can be set; the three-level modes, Advanced settings, and Single/Dual wallpapers are module (Root) features — when the module is inactive, the mode is locked to Default, Advanced settings are hidden, and the state is fixed to "Currently working in Default".

#### Root

1. Activate the module and make sure all scopes are checked (on tablets, System UI can be left unchecked);
2. Reboot the device;
3. Set the home-screen and/or lock-screen wallpaper through this app or the original system method;
4. In the **Wallpaper effects** card, select the effect type and the Default/Enhanced/Force mode (effects apply immediately; after switching modes, tap "Restart Wallpaper");
5. Dual light/dark wallpapers: choose **Dual wallpaper** in the app's wallpaper card, select images for light and dark modes separately, and set light/dark home + lock-screen wallpapers together in one tap;
6. Wallpaper anti-darkening has been enabled by default since 1.10.0.
7. To fine-tune the frosted/blur/lens radii: expand **Advanced settings** under Frosted glass, enter values (leave blank to restore defaults), save, then tap **Set home/lock-screen wallpaper effect** again.
   > If the home screen briefly goes black after rebooting, manually stop the **Wallpaper** app once in system Settings.

### Compatibility

| Mode | Device | Status |
| :--- | :--- | :--- |
| **Root** | Xiaomi 17 Ultra, Xiaomi Pad 8 Pro | ✅ Tested |
| **Shizuku** | Xiaomi 17 Ultra, Xiaomi Pad 8 Pro | ✅ Tested |
| **Root** | Other Xiaomi devices running HyperOS 3/4 | Theoretically supported |
| **Shizuku** | Other Xiaomi devices running HyperOS 3/4 | Theoretically supported; scrolling needs to be re-enabled after reboot |

Other HyperOS 3/4 devices may also work, but actual compatibility depends on the specific system version and wallpaper engine implementation.

### Building from Source

```bash
git clone https://github.com/Alex-wangwang/HyperOS3ScrollSetter.git
cd HyperOS3ScrollSetter
# Open the project in Android Studio and build
```
