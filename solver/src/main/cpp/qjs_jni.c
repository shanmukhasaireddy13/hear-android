// A small JNI bridge to QuickJS (quickjs-ng): one runtime and context per handle, with a
// memory limit, a stack limit and a time limit on each call. Sources come in and results go
// out as UTF-8 bytes (not JNI's modified UTF-8), so any text survives the trip.

#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "quickjs/quickjs.h"

typedef struct {
    JSRuntime *rt;
    JSContext *ctx;
    int64_t deadline_ms;
} Engine;

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static int interrupt(JSRuntime *rt, void *opaque) {
    (void) rt;
    Engine *e = opaque;
    return e->deadline_ms > 0 && now_ms() >= e->deadline_ms;
}

static void begin(Engine *e, jlong timeout_ms) {
    // Each runtime stays on one thread; its stack top is still taken afresh for every call.
    JS_UpdateStackTop(e->rt);
    e->deadline_ms = timeout_ms > 0 ? now_ms() + timeout_ms : 0;
}

static void throw_java(JNIEnv *env, const char *msg) {
    jclass c = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (c) (*env)->ThrowNew(env, c, msg);
}

// Throws the pending JS exception as a Java one, with its message (and stack when it has one).
static void throw_js(JNIEnv *env, JSContext *ctx) {
    JSValue ex = JS_GetException(ctx);
    const char *msg = JS_ToCString(ctx, ex);
    char buf[1024];
    const char *stack = NULL;
    JSValue st = JS_UNDEFINED;
    if (JS_IsError(ex)) {
        st = JS_GetPropertyStr(ctx, ex, "stack");
        if (JS_IsString(st)) stack = JS_ToCString(ctx, st);
    }
    snprintf(buf, sizeof buf, "js: %s%s%s", msg ? msg : "exception", stack ? "\n" : "", stack ? stack : "");
    if (stack) JS_FreeCString(ctx, stack);
    JS_FreeValue(ctx, st);
    if (msg) JS_FreeCString(ctx, msg);
    JS_FreeValue(ctx, ex);
    throw_java(env, buf);
}

static jbyteArray to_bytes(JNIEnv *env, const void *data, size_t len) {
    jbyteArray out = (*env)->NewByteArray(env, (jsize) len);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, (jsize) len, data);
    return out;
}

// The source must end in a NUL byte: QuickJS's parser reads up to it.
static jbyte *source_of(JNIEnv *env, jbyteArray src, jsize *len) {
    *len = (*env)->GetArrayLength(env, src);
    if (*len == 0) {
        throw_java(env, "js: empty source");
        return NULL;
    }
    jbyte *bytes = (*env)->GetByteArrayElements(env, src, NULL);
    if (bytes && bytes[*len - 1] != 0) {
        (*env)->ReleaseByteArrayElements(env, src, bytes, JNI_ABORT);
        throw_java(env, "js: source not terminated");
        return NULL;
    }
    return bytes;
}

JNIEXPORT jlong JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeNew(JNIEnv *env, jclass cls, jlong memory, jlong stack) {
    (void) cls;
    Engine *e = calloc(1, sizeof(Engine));
    if (!e) return 0;
    e->rt = JS_NewRuntime();
    if (!e->rt) {
        free(e);
        throw_java(env, "js: no runtime");
        return 0;
    }
    if (memory > 0) JS_SetMemoryLimit(e->rt, (size_t) memory);
    if (stack > 0) JS_SetMaxStackSize(e->rt, (size_t) stack);
    JS_SetInterruptHandler(e->rt, interrupt, e);
    e->ctx = JS_NewContext(e->rt);
    if (!e->ctx) {
        JS_FreeRuntime(e->rt);
        free(e);
        throw_java(env, "js: no context");
        return 0;
    }
    return (jlong) (intptr_t) e;
}

JNIEXPORT void JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeFree(JNIEnv *env, jclass cls, jlong handle) {
    (void) env;
    (void) cls;
    Engine *e = (Engine *) (intptr_t) handle;
    if (!e) return;
    JS_UpdateStackTop(e->rt);
    JS_FreeContext(e->ctx);
    JS_FreeRuntime(e->rt);
    free(e);
}

// Runs [src] as a global script and returns its value as a string (UTF-8).
JNIEXPORT jbyteArray JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeEval(JNIEnv *env, jclass cls, jlong handle, jbyteArray src, jlong timeout_ms) {
    (void) cls;
    Engine *e = (Engine *) (intptr_t) handle;
    jsize len;
    jbyte *bytes = source_of(env, src, &len);
    if (!bytes) return NULL;
    begin(e, timeout_ms);
    JSValue v = JS_Eval(e->ctx, (const char *) bytes, (size_t) len - 1, "<eval>", JS_EVAL_TYPE_GLOBAL);
    (*env)->ReleaseByteArrayElements(env, src, bytes, JNI_ABORT);
    if (JS_IsException(v)) {
        throw_js(env, e->ctx);
        return NULL;
    }
    size_t out_len;
    const char *out = JS_ToCStringLen(e->ctx, &out_len, v);
    JS_FreeValue(e->ctx, v);
    if (!out) {
        throw_js(env, e->ctx);
        return NULL;
    }
    jbyteArray result = to_bytes(env, out, out_len);
    JS_FreeCString(e->ctx, out);
    return result;
}

// Compiles [src] to bytecode, without source text or debug information.
JNIEXPORT jbyteArray JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeCompile(JNIEnv *env, jclass cls, jlong handle, jbyteArray src, jlong timeout_ms) {
    (void) cls;
    Engine *e = (Engine *) (intptr_t) handle;
    jsize len;
    jbyte *bytes = source_of(env, src, &len);
    if (!bytes) return NULL;
    begin(e, timeout_ms);
    JSValue f = JS_Eval(e->ctx, (const char *) bytes, (size_t) len - 1, "solver.js", JS_EVAL_TYPE_GLOBAL | JS_EVAL_FLAG_COMPILE_ONLY);
    (*env)->ReleaseByteArrayElements(env, src, bytes, JNI_ABORT);
    if (JS_IsException(f)) {
        throw_js(env, e->ctx);
        return NULL;
    }
    size_t size = 0;
    uint8_t *buf = JS_WriteObject(e->ctx, &size, f, JS_WRITE_OBJ_BYTECODE | JS_WRITE_OBJ_STRIP_SOURCE | JS_WRITE_OBJ_STRIP_DEBUG);
    JS_FreeValue(e->ctx, f);
    if (!buf) {
        throw_js(env, e->ctx);
        return NULL;
    }
    jbyteArray result = to_bytes(env, buf, size);
    js_free(e->ctx, buf);
    return result;
}

// Runs bytecode from nativeCompile.
JNIEXPORT void JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeRun(JNIEnv *env, jclass cls, jlong handle, jbyteArray code, jlong timeout_ms) {
    (void) cls;
    Engine *e = (Engine *) (intptr_t) handle;
    jsize len = (*env)->GetArrayLength(env, code);
    jbyte *bytes = (*env)->GetByteArrayElements(env, code, NULL);
    if (!bytes) return;
    begin(e, timeout_ms);
    JSValue f = JS_ReadObject(e->ctx, (const uint8_t *) bytes, (size_t) len, JS_READ_OBJ_BYTECODE);
    (*env)->ReleaseByteArrayElements(env, code, bytes, JNI_ABORT);
    if (JS_IsException(f)) {
        throw_js(env, e->ctx);
        return;
    }
    JSValue r = JS_EvalFunction(e->ctx, f); // takes f
    if (JS_IsException(r)) {
        throw_js(env, e->ctx);
        return;
    }
    JS_FreeValue(e->ctx, r);
}

// Bytes the runtime has allocated.
JNIEXPORT jlong JNICALL
Java_io_github_grapedjuice_ytmrs_solver_QuickJs_nativeMemory(JNIEnv *env, jclass cls, jlong handle) {
    (void) env;
    (void) cls;
    Engine *e = (Engine *) (intptr_t) handle;
    JSMemoryUsage u;
    JS_ComputeMemoryUsage(e->rt, &u);
    return (jlong) u.malloc_size;
}
