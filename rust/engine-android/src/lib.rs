//! Android 向けの音声出力と JNI。音楽ロジックは engine-core に置く。
#![cfg(target_os = "android")]

mod log;
mod output;

use jni::errors::{LogErrorAndDefault, ThrowRuntimeExAndDefault};
use jni::objects::JObject;
use jni::sys::jint;
use jni::EnvUnowned;

/// `Application.onCreate` から 1 回だけ呼ぶ。2 回目は `ndk_context` がパニックする。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_init<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    context: JObject<'local>,
) {
    env.with_env(|env| -> jni::errors::Result<()> {
        let vm = env.get_java_vm()?;
        // cpal がプロセスの終了まで参照するので、解放しない。
        let context = env.new_global_ref(&context)?.into_raw();
        // SAFETY: どちらのポインタもプロセスの終了まで有効。
        unsafe { ndk_context::initialize_android_context(vm.get_raw().cast(), context.cast()) };
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_start<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        output::send(output::Command::Start);
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_stop<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        output::send(output::Command::Stop);
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_status<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    output::status() as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_xrunCount<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    output::xrun_count() as jint
}
