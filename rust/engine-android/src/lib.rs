//! Android 向けの音声出力と JNI。音楽ロジックは engine-core に置く。
#![cfg(target_os = "android")]

mod input;
mod log;
mod output;
mod player;

use engine_core::{
    Destination, Join, Leave, Part, Patch, MAX_BLOCK, MAX_PAD_VOICES, MAX_SAMPLE_FRAMES,
    MAX_SOURCES,
};
use jni::errors::{LogErrorAndDefault, ThrowRuntimeExAndDefault};
use jni::objects::{JFloatArray, JLongArray, JObject, JShortArray, JString};
use jni::sys::{jboolean, jfloat, jint};
use jni::{Env, EnvUnowned};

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
    is_gentle: jboolean,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        output::send(output::Command::Start(is_gentle));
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

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_barPosition<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jfloat {
    output::bar_position()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_stepsPerSecond<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jfloat {
    output::steps_per_second()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_songStep<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    output::song_step() as jint
}

/// 触って演奏しない間、途切れにくさを優先する。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setRelaxed<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    is_relaxed: jboolean,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        output::send(output::Command::Relax(is_relaxed));
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

/// MIDI の送り先があるかどうかを伝える。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setSendsNotes<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    sends: jboolean,
) {
    output::set_sends_notes(sends);
}

/// 鳴らした音を、時刻とメッセージの組で `buffer` に書き、組の数を返す。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeNotes<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    buffer: JLongArray<'local>,
) -> jint {
    env.with_env(|env| write_notes(env, &buffer, output::take_note))
        .resolve::<LogErrorAndDefault>()
}

/// くり返す録音の範囲を、曲の頭から数えたステップで伝える。`length` が 0 なら、やめる。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setLoop<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    start: jint,
    length: jint,
    kept_sources: jint,
) {
    if length > 0 {
        output::CONTROLS.set_loop(start.max(0) as u32, length as u32, kept_sources as u32);
    } else {
        output::CONTROLS.clear_loop();
    }
}

/// ショー画面が音を読むかどうかを伝える。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setShowsNotes<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    shows: jboolean,
) {
    output::set_shows_notes(shows);
}

/// `takeNotes` と同じ形で、ショー画面のための音を書く。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeShowNotes<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    buffer: JLongArray<'local>,
) -> jint {
    env.with_env(|env| write_notes(env, &buffer, output::take_show_note))
        .resolve::<LogErrorAndDefault>()
}

fn write_notes(
    env: &mut Env,
    buffer: &JLongArray,
    take: fn() -> Option<(u64, [u8; 3])>,
) -> jni::errors::Result<jint> {
    let room = buffer.len(env)? / 2;
    let mut count = 0;
    while count < room {
        let Some((nanos, [status, note, velocity])) = take() else {
            break;
        };
        let message = i64::from(u32::from_le_bytes([status, note, velocity, 0]));
        buffer.set_region(env, (count * 2) as jint, &[nanos as i64, message])?;
        count += 1;
    }
    Ok(count as jint)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setRecording<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    is_recording: jboolean,
) {
    output::set_recording(is_recording);
}

/// 録音した次のひとまとまりを 16 ビットの左右交互で書き、フレーム数を返す。なければ 0。
///
/// `time` の先頭には、最初のフレームが耳に届く時刻(ナノ秒)を書く。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeSamples<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    stereo: JShortArray<'local>,
    time: JLongArray<'local>,
) -> jint {
    env.with_env(|env| -> jni::errors::Result<jint> {
        let mut samples = [0.0; MAX_BLOCK * 2];
        let Some((nanos, frames)) = output::take_samples(&mut samples) else {
            return Ok(0);
        };
        stereo.set_region(env, 0, &to_pcm(&samples)[..frames * 2])?;
        time.set_region(env, 0, &[nanos as i64])?;
        Ok(frames as jint)
    })
    .resolve::<LogErrorAndDefault>()
}

fn to_pcm(samples: &[f32; MAX_BLOCK * 2]) -> [i16; MAX_BLOCK * 2] {
    samples.map(|sample| (sample.clamp(-1.0, 1.0) * f32::from(i16::MAX)) as i16)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setCasting<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    is_casting: jboolean,
) {
    output::set_casting(is_casting);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setMuted<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    is_muted: jboolean,
) {
    output::set_muted(is_muted);
}

/// 曲を替える前に、今の曲を終わらせる。0 = 終えない、1 = ひと回りの終わりで、2 = すぐに。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setLeave<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    leave: jint,
) {
    output::CONTROLS.set_leave(match leave {
        1 => Leave::AtLapEnd,
        2 => Leave::Now,
        3 => Leave::Pass,
        _ => Leave::Stay,
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_hasLeft<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jboolean {
    output::CONTROLS.has_left()
}

/// 曲のつなぎ方。0 = フェード、1 = フィルター、2 = エコー。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setJoin<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    join: jint,
) {
    output::CONTROLS.set_join(match join {
        1 => Join::Filter,
        2 => Join::Echo,
        _ => Join::Fade,
    });
}

/// どの曲にも使う時間変化。0 = なし、1 = 少し、2 = 大きく。負なら、曲ごとの設定に従う。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setVariation<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    level: jint,
) {
    output::CONTROLS.set_variation(u32::try_from(level).ok());
}

/// Cast の機器へ送る次のひとまとまりを 16 ビットの左右交互で書き、フレーム数を返す。なければ 0。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeCastSamples<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    stereo: JShortArray<'local>,
) -> jint {
    env.with_env(|env| -> jni::errors::Result<jint> {
        let mut samples = [0.0; MAX_BLOCK * 2];
        let Some((_, frames)) = output::take_cast_samples(&mut samples) else {
            return Ok(0);
        };
        stereo.set_region(env, 0, &to_pcm(&samples)[..frames * 2])?;
        Ok(frames as jint)
    })
    .resolve::<LogErrorAndDefault>()
}

/// 前回読んでから、録音が間に合わずに捨てたフレームの数。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeLostSamples<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    output::take_lost_samples() as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_sampleRate<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    output::sample_rate() as jint
}

/// 平均の負荷を上位 16 ビット、最大の負荷を下位 16 ビットに入れて返す。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_takeLoad<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jint {
    let (average, peak) = output::take_load();
    ((average.min(0x7FFF) << 16) | peak.min(0xFFFF)) as jint
}

/// パッチの `sound` の部分を渡す。読めなければ、今の音のままで `false` を返す。
///
/// `restarts` なら曲の頭から始め、そうでなければ今の位置のまま書き換える。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setSound<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    json: JString<'local>,
    restarts: jboolean,
) -> jboolean {
    env.with_env(|env| -> jni::errors::Result<jboolean> {
        Ok(match Patch::from_json(&json.try_to_string(env)?) {
            Ok(patch) => {
                if restarts {
                    output::CONTROLS.set_patch(&patch);
                } else {
                    output::CONTROLS.edit_patch(&patch);
                }
                true
            }
            Err(reason) => {
                log::warn(&format!("bad patch: {reason}"));
                false
            }
        })
    })
    .resolve::<LogErrorAndDefault>()
}

/// 鳴らさずに、読めるパッチかだけを調べる。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_canPlay<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    json: JString<'local>,
) -> jboolean {
    env.with_env(|env| -> jni::errors::Result<jboolean> {
        Ok(Patch::from_json(&json.try_to_string(env)?).is_ok())
    })
    .resolve::<LogErrorAndDefault>()
}

/// 置き場に音があるか。あれば、残りやすくする。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_keepSample<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    name: JString<'local>,
) -> jboolean {
    env.with_env(|env| -> jni::errors::Result<jboolean> {
        Ok(output::CONTROLS.samples.keep(&name.try_to_string(env)?))
    })
    .resolve::<LogErrorAndDefault>()
}

/// 16 ビット、1 チャンネルの音を置く。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_loadSample<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    name: JString<'local>,
    samples: JShortArray<'local>,
    rate: jint,
) {
    env.with_env(|env| -> jni::errors::Result<()> {
        let mut pcm = vec![0; samples.len(env)?.min(MAX_SAMPLE_FRAMES)];
        samples.get_region(env, 0, &mut pcm)?;
        let samples: Vec<f32> = pcm
            .iter()
            .map(|s| f32::from(*s) / f32::from(i16::MAX))
            .collect();
        let rate = u32::try_from(rate).unwrap_or(0);
        output::CONTROLS
            .samples
            .load(&name.try_to_string(env)?, &samples, rate);
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

/// 1 つのパートだけを聴かせる。`part` は [`Part::ALL`] の番号で、負の数なら全部を鳴らす。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setSolo<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    part: jint,
) {
    let index = usize::try_from(part).ok();
    output::CONTROLS.set_solo(index.and_then(|i| Part::ALL.get(i).copied()));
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
            output::CONTROLS.matrix.set_contribution(source, *value);
        }
        Ok(())
    })
    .resolve::<LogErrorAndDefault>()
}

/// パッドの声部ごとの音量。空なら標準の和音に戻る。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_setPadVoices<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    levels: JFloatArray<'local>,
) {
    env.with_env(|env| -> jni::errors::Result<()> {
        let mut buffer = [0.0; MAX_PAD_VOICES];
        let count = levels.len(env)?.min(MAX_PAD_VOICES);
        levels.get_region(env, 0, &mut buffer[..count])?;
        output::CONTROLS.set_pad_voices(&buffer[..count]);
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
        output::CONTROLS
            .matrix
            .set_amount(source, destination, amount);
    }
}

/// マイクを聞き始める、またはやめる。RECORD_AUDIO の許可がある時だけ呼ぶ。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_listen<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    listens: jboolean,
) {
    input::listen(listens);
}

/// 使うマイクの番号。0 なら Android に任せる。
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_useMicrophone<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
    id: jint,
) {
    input::use_microphone(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_heardLevel<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jfloat {
    input::heard()[0]
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_cssho_kledotron_audio_NativeEngine_heardTone<'local>(
    _env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> jfloat {
    input::heard()[1]
}
