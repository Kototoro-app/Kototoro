# llama.cpp

Prebuilt CPU libraries of [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT) for arm64, commit
`f5e6915c28f10330885fcb9243a93ae98d3115ab`, and the headers that `llama_jni.cpp` needs. They run the PLaMo translation
models. `libggml-cpu-android_*.so` are the same code for different processor generations; llama.cpp loads the best one
that the device supports.

`update.sh` builds them again. The other files of the app do not depend on the version, only `llama_jni.cpp` does.
There is no GPU backend: on a Snapdragon 8 Elite, OpenCL saved a tenth of the time with the 0.8B model and needed twice
the memory.
