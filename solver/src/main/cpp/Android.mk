# QuickJS (quickjs-ng 0.16.2, MIT, in quickjs/) and the app's JNI bridge, as one small library.
LOCAL_PATH := $(call my-dir)

SIZE_CFLAGS := -Os -flto -ffunction-sections -fdata-sections -fvisibility=hidden -D_GNU_SOURCE -DNDEBUG

include $(CLEAR_VARS)
LOCAL_MODULE := quickjs
LOCAL_SRC_FILES := quickjs/quickjs.c quickjs/libregexp.c quickjs/libunicode.c quickjs/dtoa.c
# Upstream's code, built as it is: its warnings are not ours to fix.
LOCAL_CFLAGS := $(SIZE_CFLAGS) -w
include $(BUILD_STATIC_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := qjs
LOCAL_SRC_FILES := qjs_jni.c
LOCAL_CFLAGS := $(SIZE_CFLAGS) -Wall -Wextra
LOCAL_STATIC_LIBRARIES := quickjs
LOCAL_LDFLAGS := -flto -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--icf=all
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)
