use std::str::FromStr;

use rust_decimal::{Decimal, RoundingStrategy};

use crate::error::FxError;

/// Normaliza entradas con coma o punto decimal (ej. "1250,50", "1.250,50", "1,250.50",
/// "1.000.000", "1,000,000", "1 250,50", "12.") y las convierte a `rust_decimal::Decimal`
/// sin pasar jamás por f32/f64.
const MAX_AMOUNT_INPUT_LEN: usize = 32;

pub fn parse_amount(raw: &str) -> Result<Decimal, FxError> {
    if raw.len() > MAX_AMOUNT_INPUT_LEN * 2 {
        return Err(FxError::InvalidAmount(
            "El monto excede la longitud máxima permitida".to_string(),
        ));
    }

    let trimmed: String = raw
        .trim()
        .chars()
        .filter(|c| !matches!(c, ' ' | '\u{00A0}' | '\u{202F}'))
        .collect();

    if trimmed.is_empty() {
        return Ok(Decimal::ZERO);
    }

    if trimmed.len() > MAX_AMOUNT_INPUT_LEN {
        return Err(FxError::InvalidAmount(
            "El monto excede la longitud máxima permitida".to_string(),
        ));
    }

    if trimmed.starts_with('-') {
        return Err(FxError::InvalidAmount(
            "El monto no puede ser negativo".to_string(),
        ));
    }

    let cleaned = normalize_decimal_string(&trimmed)?;
    let decimal = Decimal::from_str(&cleaned)
        .map_err(|_| FxError::InvalidAmount(format!("Formato numérico no válido: '{raw}'")))?;

    if decimal.is_sign_negative() {
        return Err(FxError::InvalidAmount(
            "El monto no puede ser negativo".to_string(),
        ));
    }

    Ok(decimal)
}

fn is_valid_thousands_grouping(input: &str, sep: char, min_groups: usize) -> bool {
    let mut parts = input.split(sep);
    let Some(first) = parts.next() else {
        return false;
    };
    if first.is_empty() || first.len() > 3 || !first.chars().all(|c| c.is_ascii_digit()) {
        return false;
    }
    let mut count = 0usize;
    for part in parts {
        count += 1;
        if part.len() != 3 || !part.chars().all(|c| c.is_ascii_digit()) {
            return false;
        }
    }
    count >= min_groups
}

fn normalize_decimal_string(input: &str) -> Result<String, FxError> {
    let has_dot = input.contains('.');
    let has_comma = input.contains(',');

    let mut normalized = match (has_dot, has_comma) {
        (false, false) => input.to_string(),
        (true, false) => {
            if input.matches('.').count() > 1 {
                if is_valid_thousands_grouping(input, '.', 2) {
                    input.replace('.', "")
                } else {
                    return Err(FxError::InvalidAmount(
                        "Múltiples puntos decimales detectados".to_string(),
                    ));
                }
            } else {
                input.to_string()
            }
        }
        (false, true) => {
            if input.matches(',').count() > 1 {
                if is_valid_thousands_grouping(input, ',', 2) {
                    input.replace(',', "")
                } else {
                    return Err(FxError::InvalidAmount(
                        "Múltiples comas decimales detectadas".to_string(),
                    ));
                }
            } else {
                input.replace(',', ".")
            }
        }
        (true, true) => {
            // El último separador presente actúa como separador decimal y el otro como miles;
            // la parte entera debe respetar agrupación válida de 3 dígitos.
            let last_dot = input.rfind('.');
            let last_comma = input.rfind(',');
            let (dec_idx, thousands_sep) = match (last_dot, last_comma) {
                (Some(d), Some(c)) if c > d => (c, '.'),
                (Some(d), Some(_)) => (d, ','),
                _ => {
                    return Err(FxError::InvalidAmount(
                        "Separadores decimales inválidos".to_string(),
                    ))
                }
            };
            let int_part = &input[..dec_idx];
            let frac_part = &input[dec_idx + 1..];
            if !is_valid_thousands_grouping(int_part, thousands_sep, 1)
                || !frac_part.chars().all(|c| c.is_ascii_digit())
            {
                return Err(FxError::InvalidAmount(
                    "Formato de separadores de miles/decimal no válido".to_string(),
                ));
            }
            let clean_int = int_part.replace(thousands_sep, "");
            if frac_part.is_empty() {
                clean_int
            } else {
                format!("{clean_int}.{frac_part}")
            }
        }
    };

    // Permitir separador decimal final mientras el usuario teclea (ej. "12." o "12," -> "12").
    if normalized.ends_with('.') && normalized.len() > 1 {
        normalized.pop();
    }

    // Validar que solo contenga dígitos y a lo sumo un punto decimal
    let mut dot_seen = false;
    for ch in normalized.chars() {
        if ch.is_ascii_digit() {
            continue;
        }
        if ch == '.' && !dot_seen {
            dot_seen = true;
            continue;
        }
        return Err(FxError::InvalidAmount(format!(
            "Carácter no permitido en el monto: '{ch}'"
        )));
    }

    if normalized == "." {
        return Ok("0".to_string());
    }

    Ok(normalized)
}

/// Multiplica `amount * rate` usando aritmética decimal exacta con verificación de overflow,
/// sin redondeo intermedio para evitar doble redondeo al formatear a 2 decimales.
pub fn convert_amount(amount: Decimal, rate: Decimal) -> Result<Decimal, FxError> {
    amount
        .checked_mul(rate)
        .ok_or_else(|| FxError::InvalidAmount("Desbordamiento aritmético al convertir".to_string()))
}

/// Calcula la tasa inversa `1 / rate` con precisión decimal exacta.
/// Si redondear a 6 decimales produjera 0 (tasas muy grandes), conserva hasta 12 decimales.
pub fn inverse_rate(rate: Decimal) -> Result<Decimal, FxError> {
    if rate.is_zero() {
        return Err(FxError::Parse("La tasa de cambio no puede ser cero".to_string()));
    }
    let inv = Decimal::ONE
        .checked_div(rate)
        .ok_or_else(|| FxError::Parse("Error calculando tasa inversa".to_string()))?;
    let rounded6 = inv.round_dp_with_strategy(6, RoundingStrategy::MidpointAwayFromZero);
    if !rounded6.is_zero() {
        Ok(rounded6)
    } else {
        Ok(inv.round_dp_with_strategy(12, RoundingStrategy::MidpointAwayFromZero))
    }
}

/// Formatea un Decimal realizando un único redondeo a 2 decimales (MidpointAwayFromZero).
pub fn format_money(value: Decimal) -> String {
    let rounded = value.round_dp_with_strategy(2, RoundingStrategy::MidpointAwayFromZero);
    format!("{rounded:.2}")
}

pub fn format_rate(value: Decimal) -> String {
    let rounded6 = value.round_dp_with_strategy(6, RoundingStrategy::MidpointAwayFromZero);
    let selected = if !rounded6.is_zero() || value.is_zero() {
        rounded6
    } else {
        value.round_dp_with_strategy(12, RoundingStrategy::MidpointAwayFromZero)
    };
    selected.normalize().to_string()
}

const MAX_RATE_STR_LEN: usize = 64;
const MAX_RATE_FRAC_SCALE: u32 = 18;

/// Parsea y valida una tasa proveniente de la API o caché aceptando notación científica
/// (p. ej. `1.2e-5`) y aplicando los mismos límites que el motor JVM (`1e-12` ..= `1e12`).
pub fn parse_rate_decimal(raw: &str) -> Result<Decimal, FxError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_RATE_STR_LEN {
        return Err(FxError::Parse(format!(
            "Tasa decimal inválida o demasiado larga: '{trimmed}'"
        )));
    }

    let rate = if trimmed.contains('e') || trimmed.contains('E') {
        Decimal::from_scientific(trimmed)
    } else {
        Decimal::from_str(trimmed)
    }
    .map_err(|e| FxError::Parse(format!("Tasa decimal inválida '{trimmed}': {e}")))?;

    validate_rate_bounds(rate)
}

pub fn validate_rate_bounds(rate: Decimal) -> Result<Decimal, FxError> {
    if rate <= Decimal::ZERO {
        return Err(FxError::Parse("La tasa devuelta debe ser positiva".to_string()));
    }
    let min_rate = Decimal::from_scientific("1e-12")
        .map_err(|e| FxError::Parse(format!("Error interno de rango mínimo: {e}")))?;
    let max_rate = Decimal::from_scientific("1e12")
        .map_err(|e| FxError::Parse(format!("Error interno de rango máximo: {e}")))?;
    if rate < min_rate || rate > max_rate {
        return Err(FxError::Parse("La tasa está fuera del rango válido".to_string()));
    }
    if rate.normalize().scale() > MAX_RATE_FRAC_SCALE {
        return Err(FxError::Parse(
            "La tasa excede la precisión decimal máxima permitida".to_string(),
        ));
    }
    Ok(rate)
}

pub fn validate_currency_code(code: &str) -> Result<String, FxError> {
    let upper = code.trim().to_ascii_uppercase();
    if upper.len() != 3 || !upper.chars().all(|c| c.is_ascii_alphabetic()) {
        return Err(FxError::InvalidCurrency(code.to_string()));
    }
    Ok(upper)
}

const MAX_DATE_LEN: usize = 32;

pub fn validate_reference_date(date: &str) -> Result<String, FxError> {
    if date.chars().any(|c| c.is_control()) {
        return Err(FxError::Parse(format!("Fecha de referencia inválida: '{date}'")));
    }
    let trimmed = date.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_DATE_LEN {
        return Err(FxError::Parse(format!("Fecha de referencia inválida: '{trimmed}'")));
    }
    Ok(trimmed.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_comma_dot_trailing_and_rejects_malformed_mixed() {
        assert_eq!(parse_amount("1250,50").unwrap().to_string(), "1250.50");
        assert_eq!(parse_amount("1250.50").unwrap().to_string(), "1250.50");
        assert_eq!(parse_amount("1.250,75").unwrap().to_string(), "1250.75");
        assert_eq!(parse_amount("1,250.75").unwrap().to_string(), "1250.75");
        assert_eq!(parse_amount("1.000.000").unwrap().to_string(), "1000000");
        assert_eq!(parse_amount("1,000,000").unwrap().to_string(), "1000000");
        assert_eq!(parse_amount("1\u{00A0}250,50").unwrap().to_string(), "1250.50");
        assert_eq!(parse_amount("12.").unwrap().to_string(), "12");
        assert_eq!(parse_amount("12,").unwrap().to_string(), "12");
        assert_eq!(parse_amount("").unwrap(), Decimal::ZERO);
        assert!(parse_amount("-10").is_err());
        assert!(parse_amount("12abc").is_err());
        assert!(parse_amount("1.23.4").is_err());
        assert!(parse_amount("1.2.3,4").is_err());
        assert!(parse_amount("1,2.3").is_err());
    }

    #[test]
    fn converts_without_double_rounding_and_keeps_small_inverses() {
        let amount = parse_amount("0,1").unwrap();
        let rate = Decimal::from_str("0.2").unwrap();
        let result = convert_amount(amount, rate).unwrap();
        assert_eq!(result.to_string(), "0.02");
        assert_eq!(format_money(result), "0.02");

        let exact = convert_amount(
            Decimal::from_str("1").unwrap(),
            Decimal::from_str("1.00495").unwrap(),
        )
        .unwrap();
        assert_eq!(format_money(exact), "1.00");

        let inv = inverse_rate(Decimal::from_str("2500000").unwrap()).unwrap();
        assert!(!inv.is_zero());
        assert_eq!(format_rate(inv), "0.0000004");
    }

    #[test]
    fn parses_scientific_rates_and_enforces_shared_bounds() {
        assert_eq!(parse_rate_decimal("1.2e-5").unwrap().to_string(), "0.000012");
        assert_eq!(parse_rate_decimal("1E-12").unwrap().to_string(), "0.000000000001");
        assert_eq!(parse_rate_decimal("1e12").unwrap().normalize().to_string(), "1000000000000");
        assert!(parse_rate_decimal("0").is_err());
        assert!(parse_rate_decimal("-1.5").is_err());
        assert!(parse_rate_decimal("1e-13").is_err());
        assert!(parse_rate_decimal("1.0001e12").is_err());
        assert!(parse_rate_decimal("1e+999999").is_err());
        assert_eq!(validate_reference_date("2026-12-15").unwrap(), "2026-12-15");
        assert!(validate_reference_date("").is_err());
        assert!(validate_reference_date("2026-12-15\n").is_err());
        assert!(validate_reference_date(&"9".repeat(33)).is_err());
    }
}
