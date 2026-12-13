APP_OPTIM := release
APP_PLATFORM := android-26
APP_ABI := arm64-v8a armeabi-v7a x86_64
APP_CFLAGS := -O3 -DPKGNAME=com/unlocker/app/nativebridge -DCLSNAME=Tun2SocksBridge
APP_CPPFLAGS := -O3 -std=c++11
APP_LDFLAGS := -Wl,-z,max-page-size=16384
NDK_TOOLCHAIN_VERSION := clang
