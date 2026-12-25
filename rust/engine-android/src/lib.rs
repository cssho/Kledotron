//! Android 向けの音声出力と JNI。音楽ロジックは engine-core に置く。
#![cfg(target_os = "android")]

mod log;
mod output;

use engine_core::{Destination, MAX_SOURCES};
use jni::errors::{LogErrorAndDefault, ThrowRuntimeExAndDefault};
use jni::objects::{JFloatArray, JObject};
use jni::sys::{jfloat, jint};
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

/// 全ソースの寄与をまとめて渡す。制御レートで呼ばれる。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setContributions<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    values: JFloatArray<'local>,
) {
    env.with_env(|env| -> jni::errors::Result<()> {
        let mut buffer = [0.0; MAX_SOURCES];
        let count = values.len(env)?.min(MAX_SOURCES);
        values.get_region(env, 0, &mut buffer[..count])?;
        for (source, value) in buffer[..count].iter().enumerate() {
            output::MATRIX.set_contribution(source, *value);
        }
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setAmount<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    source: jint,
    destination: jint,
    amount: jfloat,
) {
    let destination = usize::try_from(destination)
        .ok()
        .and_then(Destination::from_index);
    if let (Ok(source), Some(destination)) = (usize::try_from(source), destination) {
        output::MATRIX.set_amount(source, destination, amount);
    }
}
