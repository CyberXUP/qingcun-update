<p align="center">
  <img src="assets/qingcun.png" width="88" height="88" alt="轻存的云朵下载图标">
</p>

<h1 align="center">轻存</h1>

<p align="center">把抖音、小红书和 B 站分享链接里的视频和图片保存到手机。</p>

<p align="center">
  <strong><a href="https://github.com/CyberXUP/qingcun-update/releases/latest">下载最新版</a></strong>
  &nbsp; · &nbsp; <a href="https://github.com/CyberXUP/qingcun-update/releases">更新记录</a>
  &nbsp; · &nbsp; <a href="https://github.com/CyberXUP/qingcun-update/issues">反馈问题</a>
</p>

<p align="center">Android 13 及以上 · 免 Root · 支持深色模式</p>

> **轻存是由 [CyberXUP](https://github.com/CyberXUP) 维护的非营利项目，源码公开，[禁止商用](LICENSE)。**
> 如您认为本项目侵犯了您的合法权益，请通过 [GitHub Issues](https://github.com/CyberXUP/qingcun-update/issues) 联系作者。我们会核实并妥善处理。请勿在公开留言中附上个人隐私或登录信息。

## 保存视频和图片

在[最新发布页](https://github.com/CyberXUP/qingcun-update/releases/latest)展开 **Assets**，下载以 `.apk` 结尾的安装包，按手机提示安装。

1. **复制链接。** 在作品的分享菜单中点「复制链接」。分享文案可以整段粘贴，一次最多提交 50 条链接，可以混合不同平台。
2. **解析作品。** 打开轻存，点「粘贴分享链接」，再点输入框右侧的上箭头。也可以在 Android 分享菜单中选择「轻存」，再点「解析」。
3. **选择要保存的内容。** 视频选好画质后，点圆形下载图标。图集可以勾选其中几张，也可以全选，再点「保存所选」。

<p align="center">
  <a href="assets/download.png"><img src="assets/download.png" width="39%" alt="轻存主页，下方是最近保存、粘贴分享链接和输入框"></a>
  &nbsp;
  <a href="assets/tasks.png"><img src="assets/tasks.png" width="39%" alt="下载任务，上方视频正在下载，下方图集选中了六张图片中的三张"></a>
</p>
<p align="center"><sub>主页与下载任务 · 任务使用示例内容 · 点图查看原图</sub></p>

下载过程中可以暂停、继续或取消任务。保存完成后，从主页左上角的侧边栏进入「最近保存」，按视频或图片浏览、搜索，长按并拖动即可连续选择多项内容，再分享或移除记录。长按单个文件，选择「再次保存」可将它复制到下载文件夹。

临时网络中断时，轻存会尝试恢复下载或切换到备用地址。若下载仍然失败，可在「设置 → 下载诊断」查看近期成功率，或主动导出脱敏日志。统计不计入取消的任务和解析失败的链接。

## 从收藏夹批量下载

在「设置 → 平台登录」登录抖音、B 站或小红书，从主页左上角打开侧边栏，进入「收藏夹」。切换到对应平台后，可以搜索、筛选，或长按拖动选择多项内容下载。抖音和小红书的图文会显示「图文」标记，从收藏夹下载时会保存整篇图集。

升级到 3.1.4 首次打开或登录后，轻存会在后台同步全部收藏夹。非计费 Wi-Fi 下会预载全部封面。使用移动数据或计费热点时，每个平台最多预载 50 张新封面，浏览时再加载当前屏幕、上方一行和下方两行。再次进入时会先显示本机已有的内容，再在后台同步。可在「设置 → 清除缓存」释放空间。下拉可手动刷新。小红书目前显示全部收藏，同步范围取决于平台网页能显示的内容。

在收藏夹右上角的菜单里可以切换列表和网格视图。多选时，下载中的作品会显示灰色选择圈。

在「平台登录」点账号旁的菜单可以切换或退出账号。部分设备需要更新 Android 系统 WebView 才能单独退出一个平台。

## 留在当前应用里，用悬浮球保存

点主页右上角的齿轮，开启「悬浮球」，按系统提示允许轻存显示在其他应用上层。以后看到喜欢的作品，**复制链接，轻点悬浮球**，就能在当前页面查看解析结果和下载进度。

<p align="center">
  <a href="assets/settings.png"><img src="assets/settings.png" width="31%" alt="常规设置中的悬浮球开关、自动下载与默认编码"></a>
  <a href="assets/bubble.png"><img src="assets/bubble.png" width="31%" alt="单击、双击、拖动和长按悬浮球的图解"></a>
  <a href="assets/appearance.png"><img src="assets/appearance.png" width="31%" alt="悬浮外观的实时预览，包含面板宽度、球体大小和透明度调节"></a>
</p>
<p align="center"><sub>常规设置 · 快捷手势 · 悬浮外观</sub></p>

- **想自己选画质**　关闭「点击悬浮球自动下载」。如果希望自动保存，可以开启「自动下载最高画质」，同一画质有多种编码时优先使用「默认编码」。
- **想把悬浮球收起来**　双击让它贴边隐藏，点边缘短条恢复。拖动可以换位置，长按会暂停下载并退出轻存。
- **想从桌面直接启动悬浮球**　依次开启「应用启动时自动开启悬浮球」和「以悬浮窗模式启动」。点桌面图标，球心会泛起水波纹。找不到球时，再点一次图标就能看到提示。

还可以在系统快捷设置中添加「轻存」磁贴，点按开关悬浮球，长按打开主界面。

## 常见问题

**文件保存在哪里？**

视频默认保存在 `Movies/轻存`，图片保存在 `Pictures/轻存`。要换目录，进入「设置 → 保存位置 → 选择保存文件夹」。

**最近保存里的文件打不开了，怎么办？**

长按失效记录，点「重新下载」。如果旧记录没有保留分享链接，请重新粘贴原链接。作品仍需在原平台可访问。

**为什么有些视频没有高清选项？**

部分画质需要登录或相应的账号权限。进入「设置 → 平台登录」，登录对应平台后重新解析。轻存内的登录状态与平台客户端相互独立。

**如何开启下载通知？**

在「设置 → 通知」开启「消息通知」，按提示授予系统权限。关闭后，如果仍有前台服务常驻通知，可点下方的「通知权限」进入系统设置调整。

**如何更新？**

开启「自动检查更新」后，每次启动都会检查新版本。以悬浮窗启动时，任务清理后可在空闲的悬浮窗中查看更新摘要。也可以进入「设置 → 应用更新」，点「检查更新」。检查和下载优先使用 Gitee，连接失败时会尝试 GitHub。下载后，轻存会校验安装包和签名，再由你确认安装。

---

请只保存你有权下载的内容。[反馈问题](https://github.com/CyberXUP/qingcun-update/issues)时，请附上轻存版本、手机型号、Android 版本和复现步骤，并遮住截图中的账号、私人链接等信息。

## 从源码构建

使用 JDK 17 和 Android SDK Platform 37.0，最低运行版本为 Android 13。用 Android Studio 打开仓库根目录，或将 `ANDROID_HOME` 指向 Android SDK，在 Windows PowerShell 中运行以下命令。macOS 和 Linux 可将 `.\gradlew.bat` 换成 `./gradlew`。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。调试签名无法覆盖官方安装包。要与官方版并存，可在命令末尾加上 `-PpocketCoexist`。公开工程使用示例测试数据，未包含官方签名材料。自行分发修改版时请更换应用标识、签名和更新来源，并标明修改内容。

## 授权和致谢

© 2026 CyberXUP。轻存采用[轻存非商业使用许可 1.0](LICENSE)。允许非商业学习、使用、修改及免费再分发，须保留署名和许可。禁止商业用途，包括收费分发、广告变现和商业服务集成。由于包含非商业限制，本项目属于源码公开项目，不符合 OSI 开源定义。

[项目署名](NOTICE) · [第三方组件与许可](THIRD_PARTY_NOTICES.md) · [数据处理与权益反馈](PRIVACY.md)
