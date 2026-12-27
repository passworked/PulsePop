# PulsePop 实例分割模型

使用 Ultralytics 发布的 [YOLO11n-seg](https://docs.ultralytics.com/models/yolo11/) 官方原始导出文件，下载自 [yolo-flutter-app v0.2.0](https://github.com/ultralytics/yolo-flutter-app/releases/tag/v0.2.0)。[yolo11n-seg.tflite](https://github.com/ultralytics/yolo-flutter-app/releases/download/v0.2.0/yolo11n-seg.tflite) 共 5,929,039 字节，SHA-256 与[官方发行资产清单](https://api.github.com/repos/ultralytics/yolo-flutter-app/releases/tags/v0.2.0) 一致。

```
d08bf9d9c2e622b69a6193b4e80c54ac96956f6ba29c14b57c347f237ad99531
```

模型默认按 AGPL-3.0 提供，许可全文见同目录 LICENSE-AGPL.txt。请参照 [Ultralytics 许可说明](https://www.ultralytics.com/license) 核对使用、源码及分发义务。闭源使用需另行评估取得厂商企业许可。本记录不代表已取得企业授权。

## 模型接口

使用 `pico-cli spatialml model inspect yolo11n-seg.tflite --format json` 核对了以下张量。此文件与同一发行页的 `yolo11n-seg_int8.tflite` 是两个不同的模型。

- images 是 float32 [1, 320, 320, 3]。将 256 × 256 帧按标定焦距还原比例，双线性插值并补边至 320 × 320，按 RGB 通道排列并除以 255。
- Identity 是 float32 [1, 116, 2100]。每个候选包含中心坐标、宽高、80 个类别得分和 32 个掩膜系数。
- Identity_1 是 float32 [1, 80, 80, 32]。对原型通道加权求和，在候选框内重采样到原图的像素中心，保留大于零的像素。
- 类别按 [COCO 80](https://docs.ultralytics.com/datasets/detect/coco/) 的零基索引。仅保留最佳分类为人物的实例（零基索引 0），类别分数须高于 0.32，同时反算检测框和掩膜的补边。

## 人体姿态校验

[Google MoveNet SinglePose Lightning INT8](https://www.kaggle.com/models/google/movenet/tfLite/singlepose-lightning-tflite-int8/1)，来源为 Google 发布的第 1 版分发包，原文件 4.tflite，仅改名为 movenet-lightning.tflite，大小 2,894,840 字节。按 [Apache 2.0](LICENSE-APACHE-2.0.txt) 提供。

```
cd7cc22fa946e5d146a7b98d496853e1923e22828d3972d579973f27f91bb105
```

输入是 RGB uint8 [1, 192, 192, 3]。按人物候选框逐一裁剪，保持物理宽高比。输出 float32 [1, 1, 17, 3]，每个关键点含 y、x、置信度。校验时只使用轮廓内或边缘附近的关键点。姿态数据不参与身份识别，不写入磁盘。每帧最多保留六个通过验证的候选。
