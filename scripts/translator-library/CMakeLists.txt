cmake_minimum_required(VERSION 3.22)
project(livesub-translator CXX C)

# Only the machine translation of sherpa-onnx, linked to the libonnxruntime.so the app already
# ships: no sherpa-onnx release has it yet, and the speech models stay on the version they were
# tested with.
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(CSRC ${SHERPA}/sherpa-onnx/csrc)
file(GLOB TRANSLATION_SOURCES ${CSRC}/offline-machine-translation*.cc)
add_library(sherpa-onnx-mt SHARED
  ${TRANSLATION_SOURCES}
  ${CSRC}/offline-text-chunk.cc
  ${CSRC}/offline-text-stream.cc
  ${CSRC}/t5gemma2-tokenizer.cc
  ${CSRC}/cpu-limit.cc
  ${CSRC}/file-utils.cc
  ${CSRC}/onnx-utils.cc
  ${CSRC}/provider.cc
  ${CSRC}/session.cc
  ${CSRC}/text-utils.cc
  ${SHERPA}/sherpa-onnx/jni/common.cc
  ${SHERPA}/sherpa-onnx/jni/offline-machine-translation.cc
  ${SHERPA}/sherpa-onnx/jni/offline-text-stream.cc
  ${UTF8PROC}/utf8proc.c
)
target_compile_definitions(sherpa-onnx-mt PRIVATE UTF8PROC_STATIC)
target_compile_options(sherpa-onnx-mt PRIVATE -ffunction-sections -fdata-sections -fvisibility=hidden
  -ffile-prefix-map=${SHERPA}=sherpa-onnx)
target_include_directories(sherpa-onnx-mt PRIVATE ${SHERPA} ${EIGEN} ${JSON}/include ${UTF8PROC} ${ONNXRUNTIME}/headers)
target_link_options(sherpa-onnx-mt PRIVATE
  -Wl,--gc-sections -Wl,--no-undefined -Wl,--build-id=none -s -Wl,-z,max-page-size=16384
  -Wl,--version-script=${SHERPA}/sherpa-onnx/jni/sherpa-onnx-symbols.lds)
target_link_libraries(sherpa-onnx-mt PRIVATE ${ONNXRUNTIME}/jni/${ANDROID_ABI}/libonnxruntime.so android log)
