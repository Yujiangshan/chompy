// TailnetNative.kt's functions, in terms of node.go's.
#include <jni.h>
#include <stdlib.h>
#include "_cgo_export.h"

#define NATIVE(type, name) JNIEXPORT type JNICALL Java_com_jeffarese_rexmobile_tailnet_TailnetNative_##name

static jstring take(JNIEnv *env, char *text) {
    jstring out = (*env)->NewStringUTF(env, text);
    free(text);
    return out;
}

NATIVE(jstring, start)(JNIEnv *env, jobject self, jstring dir, jstring name) {
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    char *out = tailnetStart((char *)d, (char *)n);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    (*env)->ReleaseStringUTFChars(env, name, n);
    return take(env, out);
}

NATIVE(jboolean, awaitChange)(JNIEnv *env, jobject self, jlong id) {
    return tailnetAwaitChange(id) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(jstring, status)(JNIEnv *env, jobject self, jlong id) {
    return take(env, tailnetStatus(id));
}

NATIVE(void, networkChanged)(JNIEnv *env, jobject self, jlong id, jstring interface_name, jstring gateway) {
    const char *i = (*env)->GetStringUTFChars(env, interface_name, NULL);
    const char *g = (*env)->GetStringUTFChars(env, gateway, NULL);
    tailnetNetworkChanged(id, (char *)i, (char *)g);
    (*env)->ReleaseStringUTFChars(env, interface_name, i);
    (*env)->ReleaseStringUTFChars(env, gateway, g);
}

NATIVE(void, close)(JNIEnv *env, jobject self, jlong id) {
    tailnetClose(id);
}

NATIVE(jstring, logout)(JNIEnv *env, jobject self, jlong id) {
    return take(env, tailnetLogout(id));
}
