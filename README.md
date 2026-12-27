# PulsePop · 脉冲爆破

PICO 混合现实射击原型。戴上头显，缓慢扫过桌面，等实物上方出现三段血条。用手柄指向物体，扣动扳机。前三次命中逐段扣血，最后一击触发碎片和计分。白光和碎片都是叠加在透视画面里的虚拟效果，实物始终存在。

## 操作

| 输入 | 效果 |
| --- | --- |
| 转头观察 | 自动寻找、分割和跟踪桌面小物件，最多同时显示六件 |
| 左手或右手扳机 | 一次按下发射一发，松开再扣可继续打 |
| 注视目标并把手柄指向附近 | 手柄直射优先。手柄方向在目标附近约 8° 内、眼睛注视目标时辅助吸附。视线不会开火 |
| 右手 A 或左手 X | 补标网格表面，再按一次移除手动标记。相机识别到该物品后会接管跟踪 |
| 按下摇杆 | 切换实景和练习，切换后分数重置。练习中 A 或 X 重置三只练习靶 |
| 握把键 | 缺少权限时再次请求相机、空间或眼动授权 |

初次测试建议把不透明的杯子、瓶子、鼠标分开放在光照均匀的桌面，距离头显约 0.5–1.5 米，尽量让物体完整入镜。自动血条出现后，先打一枪，再缓慢移动物体，检查剩下两格血条是否跟随。第三次命中后等约 5.5 秒可再次挑战。请保持周围空间畅通，避免挥动手柄撞到实物。

## 本地构建

工程根目录包含 Gradle Wrapper。使用 JDK 17、Android SDK 35 和 ARM64 PICO 真机。设置 ANDROID_HOME，或在本机 local.properties 设置 sdk.dir。依赖通过 Google、Maven Central 和火山引擎公开仓库解析。Spatial BOM 6.3.4，最低 Android API 35，包名 com.passworked.pulsepop。

```sh
./gradlew assembleDebug testDebugUnitTest
./gradlew assembleRelease
```

调试包在 `app/build/outputs/apk/debug/app-debug.apk`。PICO OS 需提供 SpatialML、双目 VST 和空间追踪。普通 Android 手机不能验证实景功能。发布构建不在工程中配置签名，平台签名交给 Vibe Lab。参见 [PICO Vibe Lab 发布指南](https://developer.picoxr.com/zh/document/distribute/upload-to-vibelab/)。

## 实现与边界

- 使用 PICO 系统的头部定位、空间网格和拍摄时间戳。相机启动时读取左相机到头显的刚体变换，校验有效性，再用曝光时刻的头显姿态投影到 Stage。若当前固件无法提供校准，使用头显原点近似。校准接口采用 [PICO 官方示例](https://github.com/Pico-Developer/PICO-Spatial-SDK-Sample-SpatialML/tree/main/perception) 中的编译期签名，实际实现由 PICO OS 提供。
- 设备端 YOLO11n-seg 和双目深度共同提供物品轮廓。恢复宽高比，交替处理全图和中央放大图。深度和色差辅助发现模型类别之外的小物体。通过颜色、尺寸、类别、速度和三维位置匹配，漏检时尝试在两帧内关联纹理。长期离开视野后重新发现可能被当作新物品。
- 直射检测使用轮廓三角形，白光按同一组像素片段生成并持续约 135 毫秒。网格模式只能沿可见网格近似表面。小物体太近、低纹理、反光、透明、遮挡和快速移动均可能导致漏检、误检、错位和滞后。未承诺识别每一类物品。相机推理速率与显示帧率是独立指标。
- 需要相机、空间数据、眼动权限。拒绝眼动时可用手柄。相机不可用时回退到空间网格。应用使用实验性 SpatialML 接口，兼容性和后续上架需要单独核实。
- 应用在设备内处理画面、深度和眼追，不保存相机原图和视线坐标，不上传数据。未将本地真机验证截图、诊断日志、私钥或本机 SDK 路径加入工程。
- 模型来源和 SHA-256 见 [MODEL-SOURCE.md](app/src/main/assets/MODEL-SOURCE.md)。模型附带 [AGPL-3.0](app/src/main/assets/LICENSE-AGPL.txt)，对外分发前需按 [模型许可说明](https://www.ultralytics.com/license) 确认源码和授权安排。
