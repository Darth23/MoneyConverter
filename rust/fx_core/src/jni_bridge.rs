use std::path::Path;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jlong, jstring, JNI_TRUE};
use jni::JNIEnv;
use serde::Serialize;

use crate::cache::{get_rate_with_default_client, CacheStatus};
use crate::decimal::{
    convert_amount, format_money, format_rate, inverse_rate, parse_amount, parse_rate_decimal,
};
use crate::error::FxError;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct BridgeSuccessResponse {
    ok: bool,
    base: String,
    quote: String,
    rate: String,
    raw_rate: String,
    inverse_rate: String,
    normalized_amount: String,
    converted_amount: String,
    date: String,
    fetched_at: u64,
    status: CacheStatus,
    warning: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct BridgeErrorResponse {
    ok: bool,
    error_code: String,
    error_message: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ConversionOnlyResponse {
    ok: bool,
    normalized_amount: String,
    converted_amount: String,
    error_code: Option<String>,
    error_message: Option<String>,
}

fn to_jstring(env: &mut JNIEnv<'_>, text: &str) -> jstring {
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => {
            let _ = env.exception_clear();
            std::ptr::null_mut()
        }
    }
}

fn read_jstring(env: &mut JNIEnv<'_>, input: &JString<'_>) -> Result<String, FxError> {
    if input.is_null() {
        return Err(FxError::Parse("Argumento JString nulo en llamada JNI".to_string()));
    }
    match env.get_string(input) {
        Ok(s) => Ok(s.into()),
        Err(e) => {
            let _ = env.exception_clear();
            Err(FxError::Parse(format!("Error leyendo JString JNI: {e}")))
        }
    }
}

fn error_json(err: &FxError) -> String {
    serde_json::to_string(&BridgeErrorResponse {
        ok: false,
        error_code: err.code().to_string(),
        error_message: err.to_string(),
    })
    .unwrap_or_else(|_| r#"{"ok":false,"errorCode":"INTERNAL","errorMessage":"Serialization error"}"#.to_string())
}

pub fn execute_rate_and_convert(
    cache_dir: &str,
    base: &str,
    quote: &str,
    amount_input: &str,
    force_refresh: bool,
    now_secs: u64,
) -> String {
    let outcome = match get_rate_with_default_client(
        Path::new(cache_dir),
        base,
        quote,
        force_refresh,
        now_secs,
    ) {
        Ok(res) => res,
        Err(err) => return error_json(&err),
    };

    let amount = match parse_amount(amount_input) {
        Ok(v) => v,
        Err(err) => return error_json(&err),
    };

    let converted = match convert_amount(amount, outcome.entry.rate) {
        Ok(v) => v,
        Err(err) => return error_json(&err),
    };

    let inv = match inverse_rate(outcome.entry.rate) {
        Ok(v) => v,
        Err(err) => return error_json(&err),
    };

    let payload = BridgeSuccessResponse {
        ok: true,
        base: outcome.entry.base,
        quote: outcome.entry.quote,
        rate: format_rate(outcome.entry.rate),
        raw_rate: outcome.entry.rate.to_string(),
        inverse_rate: format_rate(inv),
        normalized_amount: amount.normalize().to_string(),
        converted_amount: format_money(converted),
        date: outcome.entry.date,
        fetched_at: outcome.entry.fetched_at,
        status: outcome.status,
        warning: outcome.warning,
    };

    serde_json::to_string(&payload).unwrap_or_else(|e| error_json(&FxError::Parse(e.to_string())))
}

pub fn execute_convert_only(amount_input: &str, rate_str: &str) -> String {
    let rate = match parse_rate_decimal(rate_str) {
        Ok(r) => r,
        Err(_) => {
            return serde_json::to_string(&ConversionOnlyResponse {
                ok: false,
                normalized_amount: "0".to_string(),
                converted_amount: "0.00".to_string(),
                error_code: Some("INVALID_RATE".to_string()),
                error_message: Some("Tasa inválida".to_string()),
            })
            .unwrap_or_default()
        }
    };

    let amt = match parse_amount(amount_input) {
        Ok(v) => v,
        Err(err) => {
            return serde_json::to_string(&ConversionOnlyResponse {
                ok: false,
                normalized_amount: "0".to_string(),
                converted_amount: "0.00".to_string(),
                error_code: Some(err.code().to_string()),
                error_message: Some(err.to_string()),
            })
            .unwrap_or_default()
        }
    };

    match convert_amount(amt, rate) {
        Ok(converted) => serde_json::to_string(&ConversionOnlyResponse {
            ok: true,
            normalized_amount: amt.normalize().to_string(),
            converted_amount: format_money(converted),
            error_code: None,
            error_message: None,
        })
        .unwrap_or_default(),
        Err(err) => serde_json::to_string(&ConversionOnlyResponse {
            ok: false,
            normalized_amount: "0".to_string(),
            converted_amount: "0.00".to_string(),
            error_code: Some("OVERFLOW".to_string()),
            error_message: Some(err.to_string()),
        })
        .unwrap_or_default(),
    }
}

// Símbolo JNI exportado: el `#[no_mangle]` es imprescindible para que la JVM lo localice
// por nombre. Es el único punto del crate donde se permite (explícitamente) el lint unsafe.
#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_example_rust_RustFxBridge_nativeGetRateAndConvert<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    cache_dir: JString<'local>,
    base: JString<'local>,
    quote: JString<'local>,
    amount_input: JString<'local>,
    force_refresh: jboolean,
    now_secs: jlong,
) -> jstring {
    let json = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        (|| -> Result<String, FxError> {
            let cache_dir_str = read_jstring(&mut env, &cache_dir)?;
            let base_str = read_jstring(&mut env, &base)?;
            let quote_str = read_jstring(&mut env, &quote)?;
            let amount_str = read_jstring(&mut env, &amount_input)?;
            let ts = u64::try_from(now_secs.max(0)).unwrap_or(0);
            Ok(execute_rate_and_convert(
                &cache_dir_str,
                &base_str,
                &quote_str,
                &amount_str,
                force_refresh == JNI_TRUE,
                ts,
            ))
        })()
        .unwrap_or_else(|e| error_json(&e))
    }))
    .unwrap_or_else(|_| error_json(&FxError::Parse("Fallo interno en núcleo nativo Rust".to_string())));

    to_jstring(&mut env, &json)
}

#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_example_rust_RustFxBridge_nativeConvertWithRate<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    amount_input: JString<'local>,
    rate_str: JString<'local>,
) -> jstring {
    let json = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        (|| -> Result<String, FxError> {
            let amount = read_jstring(&mut env, &amount_input)?;
            let rate = read_jstring(&mut env, &rate_str)?;
            Ok(execute_convert_only(&amount, &rate))
        })()
        .unwrap_or_else(|e| error_json(&e))
    }))
    .unwrap_or_else(|_| error_json(&FxError::Parse("Fallo interno en cálculo decimal Rust".to_string())));

    to_jstring(&mut env, &json)
}

#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_example_rust_RustFxBridge_nativeListCachedRates<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    cache_dir: JString<'local>,
    now_secs: jlong,
) -> jstring {
    let json = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        (|| -> Result<String, FxError> {
            let dir = read_jstring(&mut env, &cache_dir)?;
            let ts = u64::try_from(now_secs.max(0)).unwrap_or(0);
            let items = crate::cache::list_cached_rates(Path::new(&dir), ts)?;
            serde_json::to_string(&items).map_err(|e| FxError::Parse(e.to_string()))
        })()
        .unwrap_or_else(|_| "[]".to_string())
    }))
    .unwrap_or_else(|_| "[]".to_string());

    to_jstring(&mut env, &json)
}
