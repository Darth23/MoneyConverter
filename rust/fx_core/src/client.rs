use std::io::Read;
use std::sync::OnceLock;
use std::time::Duration;

use rust_decimal::Decimal;
use serde::Deserialize;

use crate::decimal::{parse_rate_decimal, validate_currency_code, validate_reference_date};
use crate::error::FxError;

const FRANKFURTER_V2_BASE_URL: &str = "https://api.frankfurter.dev/v2";
const MAX_RESPONSE_BYTES: u64 = 64 * 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ApiRateResponse {
    pub date: String,
    pub base: String,
    pub quote: String,
    pub rate: Decimal,
}

#[derive(Debug, Deserialize)]
struct RawFrankfurterV2Rate {
    date: String,
    base: String,
    quote: String,
    rate: serde_json::Number,
}

pub struct FrankfurterClient {
    agent: ureq::Agent,
}

impl Default for FrankfurterClient {
    fn default() -> Self {
        Self::new()
    }
}

impl FrankfurterClient {
    pub fn new() -> Self {
        let agent = ureq::AgentBuilder::new()
            .timeout_connect(Duration::from_secs(10))
            .timeout_read(Duration::from_secs(12))
            .timeout(Duration::from_secs(20))
            .redirects(0)
            .user_agent("DivisaFX-Android-RustCore/1.0")
            .build();
        Self { agent }
    }

    /// Instancia compartida para reutilizar el pool de conexiones HTTP y el contexto TLS (rustls).
    pub fn shared() -> &'static Self {
        static INSTANCE: OnceLock<FrankfurterClient> = OnceLock::new();
        INSTANCE.get_or_init(Self::new)
    }

    /// Consulta GET https://api.frankfurter.dev/v2/rate/{base}/{quote} usando rustls puro.
    pub fn fetch_rate(&self, base: &str, quote: &str) -> Result<ApiRateResponse, FxError> {
        let base_code = validate_currency_code(base)?;
        let quote_code = validate_currency_code(quote)?;

        if base_code == quote_code {
            return Ok(ApiRateResponse {
                date: "1:1".to_string(),
                base: base_code,
                quote: quote_code,
                rate: Decimal::ONE,
            });
        }

        let url = format!("{FRANKFURTER_V2_BASE_URL}/rate/{base_code}/{quote_code}");
        let response = match self.agent.get(&url).call() {
            Ok(resp) => resp,
            Err(ureq::Error::Status(code, _)) => return Err(FxError::HttpStatus(code)),
            Err(ureq::Error::Transport(err)) => return Err(FxError::Network(err.to_string())),
        };

        if let Some(len_hdr) = response.header("Content-Length") {
            if let Ok(declared_len) = len_hdr.trim().parse::<u64>() {
                if declared_len > MAX_RESPONSE_BYTES {
                    return Err(FxError::Parse(format!(
                        "Respuesta HTTP excede el límite de {MAX_RESPONSE_BYTES} bytes"
                    )));
                }
            }
        }

        let mut buf = Vec::new();
        response
            .into_reader()
            .take(MAX_RESPONSE_BYTES + 1)
            .read_to_end(&mut buf)
            .map_err(|e| FxError::Network(format!("Error leyendo respuesta HTTP: {e}")))?;

        if buf.len() as u64 > MAX_RESPONSE_BYTES {
            return Err(FxError::Parse(format!(
                "Respuesta HTTP excede el límite de {MAX_RESPONSE_BYTES} bytes"
            )));
        }

        let body = String::from_utf8(buf)
            .map_err(|e| FxError::Parse(format!("Respuesta HTTP no es UTF-8 válido: {e}")))?;

        let parsed = parse_frankfurter_v2_json(&body)?;
        if parsed.base != base_code || parsed.quote != quote_code {
            return Err(FxError::Parse(format!(
                "Par inesperado en respuesta API: se pidió {base_code}/{quote_code} y llegó {}/{}",
                parsed.base, parsed.quote
            )));
        }

        Ok(parsed)
    }
}

pub fn parse_frankfurter_v2_json(json_str: &str) -> Result<ApiRateResponse, FxError> {
    let raw: RawFrankfurterV2Rate = serde_json::from_str(json_str)
        .map_err(|e| FxError::Parse(format!("JSON inválido de Frankfurter v2: {e}")))?;

    // Con feature `arbitrary_precision` en serde_json, `as_str()` devuelve la representación textual exacta
    let rate = parse_rate_decimal(raw.rate.as_str())?;

    Ok(ApiRateResponse {
        date: validate_reference_date(&raw.date)?,
        base: validate_currency_code(&raw.base)?,
        quote: validate_currency_code(&raw.quote)?,
        rate,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_v2_payload_without_float_precision_loss() {
        let payload = r#"{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1.0503123456789}"#;
        let parsed = parse_frankfurter_v2_json(payload).unwrap();
        assert_eq!(parsed.base, "EUR");
        assert_eq!(parsed.quote, "USD");
        assert_eq!(parsed.date, "2026-12-15");
        assert_eq!(parsed.rate.to_string(), "1.0503123456789");
    }
}
