use std::str::FromStr;

use rust_decimal::prelude::ToPrimitive;
use rust_decimal::{Decimal, RoundingStrategy};

use crate::error::FxError;

/// Normaliza entradas con coma o punto decimal (ej. "1250,50", "1.250,50", "1,250.50", "1250.50")
/// y las convierte a `rust_decimal::Decimal` sin pasar jamás por f32/f64.
pub fn parse_amount(raw: &str) -> Result<Decimal, FxError> {
    let trimmed = raw.trim().replace(' ', "");
    if trimmed.is_empty() {
        return Ok(Decimal::ZERO);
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

fn normalize_decimal_string(input: &str) -> Result<String, FxError> {
    let has_dot = input.contains('.');
    let has_comma = input.contains(',');

    let normalized = match (has_dot, has_comma) {
        (false, false) => input.to_string(),
        (true, false) => {
            if input.matches('.').count() > 1 {
                return Err(FxError::InvalidAmount(
                    "Múltiples puntos decimales detectados".to_string(),
                ));
            }
            input.to_string()
        }
        (false, true) => {
            if input.matches(',').count() > 1 {
                return Err(FxError::InvalidAmount(
                    "Múltiples comas decimales detectadas".to_string(),
                ));
            }
            input.replace(',', ".")
        }
        (true, true) => {
            // El último separador presente actúa como separador decimal y el otro como miles
            let last_dot = input.rfind('.');
            let last_comma = input.rfind(',');
            match (last_dot, last_comma) {
                (Some(d), Some(c)) if c > d => input.replace('.', "").replace(',', "."),
                (Some(_), Some(_)) => input.replace(',', ""),
                _ => input.to_string(),
            }
        }
    };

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

/// Multiplica `amount * rate` usando aritmética decimal exacta con verificación de overflow.
pub fn convert_amount(amount: Decimal, rate: Decimal) -> Result<Decimal, FxError> {
    let product = amount
        .checked_mul(rate)
        .ok_or_else(|| FxError::InvalidAmount("Desbordamiento aritmético al convertir".to_string()))?;

    Ok(product.round_dp_with_strategy(4, RoundingStrategy::MidpointAwayFromZero))
}

/// Calcula la tasa inversa `1 / rate` con precisión decimal exacta.
pub fn inverse_rate(rate: Decimal) -> Result<Decimal, FxError> {
    if rate.is_zero() {
        return Err(FxError::Parse("La tasa de cambio no puede ser cero".to_string()));
    }
    let inv = Decimal::ONE
        .checked_div(rate)
        .ok_or_else(|| FxError::Parse("Error calculando tasa inversa".to_string()))?;
    Ok(inv.round_dp_with_strategy(6, RoundingStrategy::MidpointAwayFromZero))
}

/// Formatea un Decimal eliminando ceros innecesarios a la derecha, manteniendo mínimo 2 decimales para montos.
pub fn format_money(value: Decimal) -> String {
    let rounded = value.round_dp_with_strategy(2, RoundingStrategy::MidpointAwayFromZero);
    format!("{rounded:.2}")
}

pub fn format_rate(value: Decimal) -> String {
    let normalized = value.round_dp_with_strategy(6, RoundingStrategy::MidpointAwayFromZero).normalize();
    let _ = normalized.to_string().len(); // Garantizar representación limpia
    normalized.to_string()
}

pub fn validate_currency_code(code: &str) -> Result<String, FxError> {
    let upper = code.trim().to_ascii_uppercase();
    if upper.len() != 3 || !upper.chars().all(|c| c.is_ascii_alphabetic()) {
        return Err(FxError::InvalidCurrency(code.to_string()));
    }
    Ok(upper)
}

#[allow(dead_code)]
fn _ensure_no_float_needed(d: Decimal) -> Option<u64> {
    d.trunc().to_u64()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_comma_and_dot_inputs() {
        assert_eq!(parse_amount("1250,50").unwrap().to_string(), "1250.50");
        assert_eq!(parse_amount("1250.50").unwrap().to_string(), "1250.50");
        assert_eq!(parse_amount("1.250,75").unwrap().to_string(), "1250.75");
        assert_eq!(parse_amount("1,250.75").unwrap().to_string(), "1250.75");
        assert_eq!(parse_amount("").unwrap(), Decimal::ZERO);
        assert!(parse_amount("-10").is_err());
        assert!(parse_amount("12abc").is_err());
    }

    #[test]
    fn converts_with_exact_decimal_math() {
        let amount = parse_amount("0,1").unwrap();
        let rate = Decimal::from_str("0.2").unwrap();
        let result = convert_amount(amount, rate).unwrap();
        assert_eq!(result.to_string(), "0.0200");
        assert_eq!(format_money(result), "0.02");
    }
}
