# 轻存 Android UI

CyberXUP · Android Views · Java 17 · minSdk 26。随附 [非商业使用许可](LICENSE)。组件不申请权限，不依赖账号、网络、轻存的 Application 或主题资源。

## 迁移

将 qingcun-ui 整个目录放到 Android 工程根目录。根工程需要已提供 Android Gradle Plugin。当前验证环境使用 AGP 9.2.1、compileSdk 37。跨版本时按宿主项目调整插件声明和 compileSdk。

在 settings.gradle 中加入 `include ':qingcun-ui'`，在应用模块的 dependencies 中加入 `implementation project(':qingcun-ui')`。若直接用编译产物，将 AAR 放进 app/libs，采用 `implementation files('libs/qingcun-ui-release.aar')`，两种方式选一种。

## 示例

```java
import com.cyberxup.qingcun.ui.Controls;
import com.cyberxup.qingcun.ui.FloatingSurface;
import com.cyberxup.qingcun.ui.SelectionTile;
import com.cyberxup.qingcun.ui.DownloadSymbol;

// host 为 Activity。宿主提供颜色、事件和状态。
var bar = Controls.row(host);
bar.setClipChildren(false);
bar.setClipToPadding(false);
var back = Controls.iconAction(host, com.cyberxup.qingcun.ui.R.drawable.qc_back,
        "返回", 0xff161617, v -> host.finish());
FloatingSurface.apply(back, 0xffffffff, false, true);
bar.addView(back);
var toggle = Controls.toggle(host, 0xff0d0d0d, false, true);
var button = new android.widget.Button(host);
button.setText("确定");
Controls.pill(button, Controls.Tone.PRIMARY, 44, 0xff0d0d0d, 0xff161617, false);
var row = new SelectionTile(host, false, 0xff0d0d0d);
row.addView(new android.widget.TextView(host));
row.finishContent();
row.setChoice(true, false, false, false, 0);
var status = new DownloadSymbol(Controls.dp(host,16), 0xffffffff);
status.setDone(true);
```

- Controls 提供圆角、轮廓、容器、按压反馈、对比色、胶囊按钮、图标按钮和两档开关。主题切换时由宿主重新绑定颜色。
- FloatingSurface.apply 的参数为控件、底色、深色模式和是否附带水波反馈。按钮行及其上层为阴影留出 18dp 左右空间，避免裁切。组合按钮只对外层调用一次。把滚动内容单独放在裁剪容器里。
- SelectionTile 构造参数为上下文、是否网格、主题色。添加内容后调用 finishContent。setChoice 依次传入是否展示、是否选中、是否可选、是否动画和延迟毫秒数。列表右侧预留 48dp。业务层要同时阻止禁用项的点击和范围选择。
- DownloadSymbol 使用像素尺寸和图标颜色，设置为 TextView 或 ImageView 的 Drawable 后由 Android 驱动动画。
- 图标在 src/main/res/drawable 中，以 qc_ 开头。UI 尺寸、图标与布局不依赖原应用包名。
