# PulsePop · 脉冲爆破

PICO 混合现实游戏原型，1.1 版只对头显前方的人物做实例分割。戴上头显，让愿意参与的同伴进入外向相机视野。每个人有独立的三格血条，最多同时显示六个。青柠色描边表示已经识别，青色表示已锁定。扣动扳机命中时，人物轮廓会闪白约 200 毫秒。第三次命中触发虚拟碎片和计分，约 5.5 秒后重生。

所有视觉效果都叠加在透视画面上。请保持活动空间畅通，避免挥动手柄触碰他人或物品。

## 操作

| 输入 | 效果 |
| --- | --- |
| 观察前方 | 自动识别人物并持续更新轮廓。优先让同伴的头、肩膀和上半身清楚入镜 |
| 左右手柄扳机 | 按一次发射一发，松开再扣可继续 |
| 注视并指向附近 | 手柄直射优先。眼追辅助修正小幅偏差，视线本身不会开火 |
| 右手 A 或左手 X | 检查扫描状态，识别中断时重连。实景中不能在空白处手动添加目标 |
| 按下摇杆 | 实景和练习之间切换，分数重置。练习中 A 或 X 重置三只虚拟练习靶 |
| 握把键 | 缺少权限时再次请求相机、空间或眼动授权 |

## 实现与边界

- 使用 PICO 的头部定位与双目相机。启动时读取相机到头显的变换，验证刚体矩阵，用曝光时刻的头显姿态把像素投影到 Stage。相机校准失败时用头显原点近似。接口采用 [PICO 官方示例](https://github.com/Pico-Developer/PICO-Spatial-SDK-Sample-SpatialML/tree/main/perception) 的编译期签名，实现在 PICO OS 内。
- 使用 YOLO11n-seg 的人物类别提取掩膜，MoveNet 检查同一掩膜内的身体关键点，清晰姿态连续两帧确认后进入游戏。侧身等遮挡场景需要更强的人物分类证据和连续三帧重叠的轮廓。不会把桌面、无类别的几何凸起或房间网格直接加入本轮。手柄直射与白光都按掩膜三角形判定，保留手臂与身体间的空隙。
- 只在短时漏检时用颜色、纹理和深度辅助跟踪。持续遮挡、远离和快速移动可能使目标消失或重新计血。人物照片、屏幕和相似外形也可能误识别。姿态检查无法证明是真人。人物轮廓按估计距离投影，未做完整人体三维重建。深度不足时以两米估算并在界面提示。
- 相机、空间及眼动数据在头显内处理，不保存相机原图、视线或人体关键点，不上传。眼动权限缺失时仍可使用手柄。相机不可用时可切换至练习。SpatialML 使用实验性接口，系统版本和商店兼容性需要另行核实。
- 两个模型的来源、许可、文件校验值见 [模型说明](app/src/main/assets/MODEL-SOURCE.md)。源码仓库公开不代表另行授予所有素材和模型的使用许可。

## 本地构建与 Vibe Lab

工程根目录包含 Gradle Wrapper。使用 JDK 17 或 21、Android SDK 35 和 ARM64 PICO 真机。设置 ANDROID_HOME，或在本机 local.properties 设置 sdk.dir。依赖从 Google、Maven Central 和火山引擎公开仓库解析。Spatial BOM 6.3.4，包名 com.passworked.pulsepop。

```sh
./gradlew assembleDebug testDebugUnitTest
./gradlew assembleRelease
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。发布构建未配置签名，Vibe Lab 云打包时由平台签名。参见 [PICO Vibe Lab 指南](https://developer.picoxr.com/zh/document/distribute/upload-to-vibelab/)。
