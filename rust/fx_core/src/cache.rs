use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::client::FrankfurterClient;
use crate::decimal::validate_currency_code;
use crate::error::FxError;

/// TTL estricto de 1 hora (3600 segundos) para respetar la política de uso justo.
pub const CACHE_TTL_SECONDS: u64 = 3600;
const CACHE_FILENAME: &str = "fx_rates_cache.json";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum CacheStatus {
    Updated,
    Cached,
    OfflineStale,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CachedRateEntry {
    pub base: String,
    pub quote: String,
    pub rate: Decimal,
    pub date: String,
    pub fetched_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RateOutcome {
    pub entry: CachedRateEntry,
    pub status: CacheStatus,
    pub warning: Option<String>,
}

pub struct RateRepository<'a, F>
where
    F: Fn(&str, &str) -> Result<crate::client::ApiRateResponse, FxError>,
{
    cache_path: PathBuf,
    fetcher: &'a F,
}

impl<'a, F> RateRepository<'a, F>
where
    F: Fn(&str, &str) -> Result<crate::client::ApiRateResponse, FxError>,
{
    pub fn new(cache_dir: &Path, fetcher: &'a F) -> Self {
        Self {
            cache_path: cache_dir.join(CACHE_FILENAME),
            fetcher,
        }
    }

    pub fn get_rate(
        &self,
        base: &str,
        quote: &str,
        force_refresh: bool,
        now_secs: u64,
    ) -> Result<RateOutcome, FxError> {
        let base_code = validate_currency_code(base)?;
        let quote_code = validate_currency_code(quote)?;

        if base_code == quote_code {
            return Ok(RateOutcome {
                entry: CachedRateEntry {
                    base: base_code,
                    quote: quote_code,
                    rate: Decimal::ONE,
                    date: "1:1".to_string(),
                    fetched_at: now_secs,
                },
                status: CacheStatus::Updated,
                warning: None,
            });
        }

        let pair_key = format!("{base_code}_{quote_code}");
        let mut cache_map = self.load_cache_map().unwrap_or_default();

        if !force_refresh {
            if let Some(existing) = cache_map.get(&pair_key) {
                let age = now_secs.saturating_sub(existing.fetched_at);
                if age < CACHE_TTL_SECONDS {
                    return Ok(RateOutcome {
                        entry: existing.clone(),
                        status: CacheStatus::Cached,
                        warning: None,
                    });
                }
            }
        }

        match (self.fetcher)(&base_code, &quote_code) {
            Ok(fresh) => {
                let entry = CachedRateEntry {
                    base: fresh.base,
                    quote: fresh.quote,
                    rate: fresh.rate,
                    date: fresh.date,
                    fetched_at: now_secs,
                };
                cache_map.insert(pair_key, entry.clone());
                self.save_cache_map(&cache_map)?;
                Ok(RateOutcome {
                    entry,
                    status: CacheStatus::Updated,
                    warning: None,
                })
            }
            Err(net_err) => {
                // Fallback sin conexión: usar la última tasa cacheada aunque esté vencida (> 1h)
                if let Some(stale) = cache_map.get(&pair_key) {
                    Ok(RateOutcome {
                        entry: stale.clone(),
                        status: CacheStatus::OfflineStale,
                        warning: Some(net_err.to_string()),
                    })
                } else {
                    Err(FxError::NoOfflineCache(pair_key))
                }
            }
        }
    }

    fn load_cache_map(&self) -> Result<HashMap<String, CachedRateEntry>, FxError> {
        if !self.cache_path.exists() {
            return Ok(HashMap::new());
        }
        let content = fs::read_to_string(&self.cache_path)
            .map_err(|e| FxError::Storage(format!("No se pudo leer la caché: {e}")))?;
        serde_json::from_str(&content)
            .map_err(|e| FxError::Parse(format!("Caché JSON corrupta: {e}")))
    }

    fn save_cache_map(&self, map: &HashMap<String, CachedRateEntry>) -> Result<(), FxError> {
        if let Some(parent) = self.cache_path.parent() {
            fs::create_dir_all(parent)
                .map_err(|e| FxError::Storage(format!("No se pudo crear directorio de caché: {e}")))?;
        }
        let serialized = serde_json::to_string_pretty(map)
            .map_err(|e| FxError::Parse(format!("Error serializando caché: {e}")))?;

        let tmp_path = self.cache_path.with_extension("json.tmp");
        fs::write(&tmp_path, serialized)
            .map_err(|e| FxError::Storage(format!("Error escribiendo caché temporal: {e}")))?;
        fs::rename(&tmp_path, &self.cache_path)
            .map_err(|e| FxError::Storage(format!("Error actualizando archivo de caché: {e}")))?;
        Ok(())
    }
}

pub fn get_rate_with_default_client(
    cache_dir: &Path,
    base: &str,
    quote: &str,
    force_refresh: bool,
    now_secs: u64,
) -> Result<RateOutcome, FxError> {
    let client = FrankfurterClient::new();
    let fetcher = |b: &str, q: &str| client.fetch_rate(b, q);
    let repo = RateRepository::new(cache_dir, &fetcher);
    repo.get_rate(base, quote, force_refresh, now_secs)
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CachedRateSummary {
    pub pair_key: String,
    pub base: String,
    pub quote: String,
    pub rate: String,
    pub date: String,
    pub fetched_at: u64,
    pub ttl_remaining_seconds: u64,
    pub is_expired: bool,
}

pub fn list_cached_rates(cache_dir: &Path, now_secs: u64) -> Result<Vec<CachedRateSummary>, FxError> {
    let cache_path = cache_dir.join(CACHE_FILENAME);
    if !cache_path.exists() {
        return Ok(Vec::new());
    }
    let content = fs::read_to_string(&cache_path)
        .map_err(|e| FxError::Storage(format!("No se pudo leer la caché: {e}")))?;
    let map: HashMap<String, CachedRateEntry> = serde_json::from_str(&content)
        .map_err(|e| FxError::Parse(format!("Caché JSON corrupta: {e}")))?;

    let mut items: Vec<CachedRateSummary> = map
        .into_iter()
        .map(|(pair_key, entry)| {
            let age = now_secs.saturating_sub(entry.fetched_at);
            let remaining = CACHE_TTL_SECONDS.saturating_sub(age);
            CachedRateSummary {
                pair_key,
                base: entry.base,
                quote: entry.quote,
                rate: crate::decimal::format_rate(entry.rate),
                date: entry.date,
                fetched_at: entry.fetched_at,
                ttl_remaining_seconds: remaining,
                is_expired: age >= CACHE_TTL_SECONDS,
            }
        })
        .collect();

    items.sort_by(|a, b| b.fetched_at.cmp(&a.fetched_at));
    Ok(items)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::client::ApiRateResponse;
    use std::cell::Cell;
    use std::str::FromStr;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("fx_core_test_{name}_{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn returns_cached_within_ttl_without_network() {
        let dir = temp_dir("ttl_hit");
        let calls = Cell::new(0);
        let fetcher = |b: &str, q: &str| {
            calls.set(calls.get() + 1);
            Ok(ApiRateResponse {
                date: "2026-12-15".to_string(),
                base: b.to_string(),
                quote: q.to_string(),
                rate: Decimal::from_str("1.0503").unwrap(),
            })
        };

        let repo = RateRepository::new(&dir, &fetcher);
        let first = repo.get_rate("EUR", "USD", false, 1_000).unwrap();
        assert_eq!(first.status, CacheStatus::Updated);
        assert_eq!(calls.get(), 1);

        // 30 minutos después -> sigue en caché, sin llamada de red
        let second = repo.get_rate("EUR", "USD", false, 2_800).unwrap();
        assert_eq!(second.status, CacheStatus::Cached);
        assert_eq!(calls.get(), 1);

        // Fuerza actualización ignorando TTL
        let forced = repo.get_rate("EUR", "USD", true, 2_900).unwrap();
        assert_eq!(forced.status, CacheStatus::Updated);
        assert_eq!(calls.get(), 2);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn falls_back_to_stale_cache_when_offline() {
        let dir = temp_dir("offline_stale");
        let online = Cell::new(true);
        let fetcher = |b: &str, q: &str| {
            if online.get() {
                Ok(ApiRateResponse {
                    date: "2026-12-15".to_string(),
                    base: b.to_string(),
                    quote: q.to_string(),
                    rate: Decimal::from_str("19.85").unwrap(),
                })
            } else {
                Err(FxError::Network("sin internet".to_string()))
            }
        };

        let repo = RateRepository::new(&dir, &fetcher);
        let initial = repo.get_rate("USD", "MXN", false, 1_000).unwrap();
        assert_eq!(initial.status, CacheStatus::Updated);

        online.set(false);
        // Han pasado más de 3600s, falla red -> debe devolver dato guardado vencido
        let stale = repo.get_rate("USD", "MXN", false, 10_000).unwrap();
        assert_eq!(stale.status, CacheStatus::OfflineStale);
        assert_eq!(stale.entry.date, "2026-12-15");
        assert_eq!(stale.entry.rate.to_string(), "19.85");

        let _ = fs::remove_dir_all(&dir);
    }
}
