# 连招编辑器（lianzhao-editor）

OPPO 游戏助手「游戏指令 / 连招」的图形化编辑器，并内嵌一个可选的 Xposed 模块。
实测：OPPO OPD2413（Android 15 / ColorOS），游戏助手 10.23.25，KernelSU + LSPosed。

## 功能

- 画布拖拽编辑触摸点（按下 / 移动 / 抬起、X/Y、延迟、触点分组）
- 增删移动步骤、撤销重做
- 自动备份 / 手动备份 / 导出 / 导入
- 支持两种格式：
  - 旧「连招」CSV：`skillA_<包名>`
  - 新「游戏指令」JSON：`A_<包名>`，`{"actionType":0|1|2,"delay":ms,"pointerId":n,"posX":px,"posY":px}`
    （0=按下，2=移动，1=抬起）
- 按指令分别设置悬浮按钮大小，支持「保存并结束助手」立即生效

## 数据位置

```
/data/data/com.oplus.games/files/{A,B,C}_<包名>
/data/data/com.oplus.games/files/lz_button_scale.txt
```

倍数文件格式：

```
default=1.7
A=1.7
B=1.0
C=1.7
```

## 内嵌 Xposed 模块（Hook.java）

作用域为 `com.oplus.games` 时：

1. **去掉「再按一次取消」**：`GameComboTriggerKeyView.onClick` 在播放中(`t=true`)忽略点击，
   等效于「冷却 = 该指令实际播放时长」
2. **按钮缩放**：构造期间临时放大 `Resources` 的 density，使布局内 dp/sp 等比放大，
   视觉尺寸与点击热区同时变大，构造结束还原
3. **触摸穿透**：点击后先设 `FLAG_NOT_TOUCHABLE`，延迟约 100ms 再启动播放，
   避免注入触摸被按钮自身拦截；播放结束（`GameComboPlayViewModel.k("FINISH")`）后恢复

## 编译

需要 Android SDK（`android.jar`、`aapt`、`zipalign`、`apksigner`）与 `dx`/`dalvik-exchange`。

```bash
bash build.sh
```

`stub/` 里是编译期用的 Xposed 接口桩，不会打进 dex。

## 关于权限（重要）

游戏助手是系统 priv-app，注入触摸依赖 signature 级权限
`com.oplus.permission.safe.KEY_EVENT`。重签名的 APK 无法获得该权限，
注入会被 system_server 静默丢弃（日志仍打印 `injectTouchEvent success`）。
因此正确用法是：保持助手为官方签名版本，仅通过 Xposed 模块定制。

## 免责声明

仅供个人设备学习与自用，请勿用于违反游戏服务条款的用途。
