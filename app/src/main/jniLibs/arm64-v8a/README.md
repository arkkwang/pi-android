# 端侧识别原生库

只保留 JNI 路径实际加载的两个库，来源为 sherpa-onnx 预编译产物（arm64-v8a）：

- `libonnxruntime.so`：ONNX Runtime 运行时，`libsherpa-onnx-jni.so` 的依赖。
- `libsherpa-onnx-jni.so`：sherpa-onnx 的 JNI 实现，Kotlin 侧由 `com.k2fsa.sherpa.onnx` 调用（`System.loadLibrary("sherpa-onnx-jni")`）。

上游同时发布的 `libsherpa-onnx-c-api.so`、`libsherpa-onnx-cxx-api.so` 供不使用 JNI、直接调 C/C++ 接口的进程使用。本应用不需要它们：`libsherpa-onnx-jni.so` 自身已内置 C API 代码，其 `DT_NEEDED` 只有 `libonnxruntime.so` 和系统库。删除这两个库可减少约 4.9 MB APK 体积；若将来改为直接调用 C API，需要把它们加回来。

更新 sherpa-onnx 版本时，两个库必须来自同一次发布，且与 `OfflineRecognizer.kt` 的 JNI 字段声明一致（该文件按字段名与原生代码对接，不能重命名或裁剪字段）。
