#include <jni.h>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

extern "C" {
int32_t aurora_init(const char* storage_path);
char* aurora_import(const char* text);
char* aurora_add_profile(const char* profile_json);
char* aurora_remove_profile(uintptr_t index);
char* aurora_activate(uintptr_t index);
int32_t aurora_deactivate();
char* aurora_snapshot();
int32_t aurora_update_config(const char* config_json);
int32_t aurora_save_profiles();
void aurora_free_string(char* ptr);
}

namespace {

std::string jstringToUtf8(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return "";
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return "";
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring utf8ToJstring(JNIEnv* env, const char* utf8) {
    if (utf8 == nullptr) {
        return env->NewStringUTF("{\"error\":\"null response from core\"}");
    }
    std::vector<jchar> utf16;
    utf16.reserve(std::strlen(utf8));
    const auto* p = reinterpret_cast<const unsigned char*>(utf8);
    while (*p != '\0') {
        uint32_t cp = 0;
        if (*p < 0x80) {
            cp = *p++;
        } else if ((*p & 0xE0) == 0xC0 && (p[1] & 0xC0) == 0x80) {
            cp = ((p[0] & 0x1F) << 6) | (p[1] & 0x3F);
            p += 2;
        } else if ((*p & 0xF0) == 0xE0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80) {
            cp = ((p[0] & 0x0F) << 12) | ((p[1] & 0x3F) << 6) | (p[2] & 0x3F);
            p += 3;
        } else if ((*p & 0xF8) == 0xF0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80 && (p[3] & 0xC0) == 0x80) {
            cp = ((p[0] & 0x07) << 18) | ((p[1] & 0x3F) << 12) | ((p[2] & 0x3F) << 6) | (p[3] & 0x3F);
            p += 4;
        } else {
            cp = 0xFFFD;
            ++p;
        }

        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

jstring consumeRustString(JNIEnv* env, char* ptr) {
    if (ptr == nullptr) {
        return env->NewStringUTF("{\"error\":\"null response from core\"}");
    }
    jstring result = utf8ToJstring(env, ptr);
    aurora_free_string(ptr);
    return result;
}

jstring statusToJstring(JNIEnv* env, int32_t code, const char* errorMsg) {
    if (code == 0) {
        return env->NewStringUTF("{\"ok\":true}");
    }
    std::string json = std::string("{\"error\":\"") + errorMsg + "\"}";
    return env->NewStringUTF(json.c_str());
}

}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeInit(JNIEnv* env, jclass, jstring storagePath) {
    std::string path = jstringToUtf8(env, storagePath);
    int32_t rc = aurora_init(path.c_str());
    return statusToJstring(env, rc, "aurora_init failed");
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeImport(JNIEnv* env, jclass, jstring text) {
    std::string raw = jstringToUtf8(env, text);
    return consumeRustString(env, aurora_import(raw.c_str()));
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeAddProfile(JNIEnv* env, jclass, jstring profileJson) {
    std::string raw = jstringToUtf8(env, profileJson);
    return consumeRustString(env, aurora_add_profile(raw.c_str()));
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeRemoveProfile(JNIEnv* env, jclass, jint index) {
    if (index < 0) {
        return env->NewStringUTF("{\"error\":\"invalid index\"}");
    }
    return consumeRustString(env, aurora_remove_profile(static_cast<uintptr_t>(index)));
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeActivate(JNIEnv* env, jclass, jint index) {
    if (index < 0) {
        return env->NewStringUTF("{\"error\":\"invalid index\"}");
    }
    return consumeRustString(env, aurora_activate(static_cast<uintptr_t>(index)));
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeDeactivate(JNIEnv* env, jclass) {
    int32_t rc = aurora_deactivate();
    return statusToJstring(env, rc, "aurora_deactivate failed");
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeSnapshot(JNIEnv* env, jclass) {
    return consumeRustString(env, aurora_snapshot());
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeUpdateConfig(JNIEnv* env, jclass, jstring configJson) {
    std::string raw = jstringToUtf8(env, configJson);
    int32_t rc = aurora_update_config(raw.c_str());
    return statusToJstring(env, rc, "aurora_update_config failed");
}

JNIEXPORT jstring JNICALL
Java_com_aurora_proxy_jni_AuroraCore_nativeSaveProfiles(JNIEnv* env, jclass) {
    int32_t rc = aurora_save_profiles();
    return statusToJstring(env, rc, "aurora_save_profiles failed");
}

JNIEXPORT void JNICALL
Java_com_aurora_proxy_jni_AuroraCore_freeString(JNIEnv* env, jclass clazz, jlong ptr) {
    (void)env;
    (void)clazz;
    if (ptr != 0) {
        aurora_free_string(reinterpret_cast<char*>(static_cast<intptr_t>(ptr)));
    }
}

}
