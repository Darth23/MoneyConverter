use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::SystemTime;

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use std::io::Read;
use crate::client::FrankfurterClient;
use crate::decimal::{validate_currency_code, validate_rate_bounds, validate_reference_date};
use crate::error::FxError;

/// TTL estricto de 1 hora (3600 segundos) para respetar la política de uso justo.
pub const CACHE_TTL_SECONDS: u64 = 3600;
const CLOCK_SKEW_TOLERANCE_SECS: u64 = 60;
const CACHE_FILENAME: &str = "fx_rates_cache.json";
const MAX_CACHE_FILE_BYTES: u64 = 512 * 1024;
const MAX_CACHE_ENTRIES: usize = 250;
const STALE_TMP_AGE_SECS: u64 = 300;

static TEMP_FILE_SEQ: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, Clone)]
struct MemoryCacheSnapshot {
    modified: Option<SystemTime>,
    len: u64,
    entries: HashMap<String, CachedRateEntry>,
}

fn cache_mutex() -> &'static Mutex<HashMap<PathBuf, MemoryCacheSnapshot>> {
    static CACHE_STATE: OnceLock<Mutex<HashMap<PathBuf, MemoryCacheSnapshot>>> = OnceLock::new();
    CACHE_STATE.get_or_init(|| Mutex::new(HashMap::new()))
}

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

fn is_offline_or_transient_error(err: &FxError) -> bool {
    match err {
        FxError::Network(_) => true,
        FxError::HttpStatus(code) => *code == 429 || *code >= 500,
        _ => false,
    }
}

fn read_cache_file_bounded(cache_path: &Path) -> Option<String> {
    let file = fs::File::open(cache_path).ok()?;
    let mut buf = Vec::new();
    file.take(MAX_CACHE_FILE_BYTES + 1).read_to_end(&mut buf).ok()?;
    if buf.len() as u64 > MAX_CACHE_FILE_BYTES {
        return None;
    }
    String::from_utf8(buf).ok()
}

fn is_entry_expired(fetched_at: u64, now_secs: u64) -> bool {
    if fetched_at > now_secs.saturating_add(CLOCK_SKEW_TOLERANCE_SECS) {
        return true;
    }
    now_secs.saturating_sub(fetched_at) >= CACHE_TTL_SECONDS
}

fn ttl_remaining_seconds(fetched_at: u64, now_secs: u64) -> u64 {
    if is_entry_expired(fetched_at, now_secs) {
        return 0;
    }
    CACHE_TTL_SECONDS.saturating_sub(now_secs.saturating_sub(fetched_at))
}

fn parse_cache_entries_lenient(content: &str) -> HashMap<String, CachedRateEntry> {
    let Ok(serde_json::Value::Object(obj)) = serde_json::from_str::<serde_json::Value>(content) else {
        return HashMap::new();
    };
    let mut map = HashMap::new();
    for (key, value) in obj {
        let Ok(entry) = serde_json::from_value::<CachedRateEntry>(value) else {
            continue;
        };
        let Ok(base) = validate_currency_code(&entry.base) else {
            continue;
        };
        let Ok(quote) = validate_currency_code(&entry.quote) else {
            continue;
        };
        if key != format!("{base}_{quote}") {
            continue;
        }
        let Ok(date) = validate_reference_date(&entry.date) else {
            continue;
        };
        if validate_rate_bounds(entry.rate).is_err() {
            continue;
        }
        map.insert(
            key,
            CachedRateEntry {
                base,
                quote,
                rate: entry.rate,
                date,
                fetched_at: entry.fetched_at,
            },
        );
    }
    map
}

fn cleanup_stale_tmp_files(cache_path: &Path) {
    let Some(parent) = cache_path.parent() else {
        return;
    };
    let Ok(dir_entries) = fs::read_dir(parent) else {
        return;
    };
    let now = SystemTime::now();
    for item in dir_entries.flatten() {
        let name = item.file_name();
        let Some(name_str) = name.to_str() else {
            continue;
        };
        if !name_str.starts_with("fx_rates_cache.") || !name_str.ends_with(".tmp") {
            continue;
        }
        let is_stale = item
            .metadata()
            .ok()
            .and_then(|m| m.modified().ok())
            .and_then(|mtime| now.duration_since(mtime).ok())
            .map(|age| age.as_secs() >= STALE_TMP_AGE_SECS)
            .unwrap_or(false);
        if is_stale {
            let _ = fs::remove_file(item.path());
        }
    }
}

fn read_cache_map_locked(
    cache_path: &Path,
    mem_caches: &mut HashMap<PathBuf, MemoryCacheSnapshot>,
) -> HashMap<String, CachedRateEntry> {
    let Ok(metadata) = fs::metadata(cache_path) else {
        mem_caches.remove(cache_path);
        return HashMap::new();
    };

    let modified = metadata.modified().ok();
    let len = metadata.len();

    if let Some(snapshot) = mem_caches.get(cache_path) {
        if snapshot.modified == modified && snapshot.len == len {
            return snapshot.entries.clone();
        }
    }

    cleanup_stale_tmp_files(cache_path);
    let entries = read_cache_file_bounded(cache_path)
        .map(|content| parse_cache_entries_lenient(&content))
        .unwrap_or_default();

    mem_caches.insert(
        cache_path.to_path_buf(),
        MemoryCacheSnapshot {
            modified,
            len,
            entries: entries.clone(),
        },
    );

    entries
}

fn write_cache_map_locked(
    cache_path: &Path,
    map: &HashMap<String, CachedRateEntry>,
    mem_caches: &mut HashMap<PathBuf, MemoryCacheSnapshot>,
) -> Result<(), FxError> {
    if let Some(parent) = cache_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| FxError::Storage(format!("No se pudo crear directorio de caché: {e}")))?;
    }
    cleanup_stale_tmp_files(cache_path);

    let mut pruned: HashMap<String, CachedRateEntry> = if map.len() > MAX_CACHE_ENTRIES {
        let mut pairs: Vec<(String, CachedRateEntry)> =
            map.iter().map(|(k, v)| (k.clone(), v.clone())).collect();
        pairs.sort_by(|a, b| b.1.fetched_at.cmp(&a.1.fetched_at));
        pairs.truncate(MAX_CACHE_ENTRIES);
        pairs.into_iter().collect()
    } else {
        map.clone()
    };

    let serialized = loop {
        let candidate = serde_json::to_string(&pruned)
            .map_err(|e| FxError::Parse(format!("Error serializando caché: {e}")))?;
        if (candidate.len() as u64) <= MAX_CACHE_FILE_BYTES || pruned.len() <= 1 {
            break candidate;
        }
        let oldest = pruned
            .iter()
            .min_by_key(|(_, entry)| entry.fetched_at)
            .map(|(k, _)| k.clone());
        if let Some(key) = oldest {
            pruned.remove(&key);
        } else {
            break candidate;
        }
    };

    let seq = TEMP_FILE_SEQ.fetch_add(1, Ordering::Relaxed);
    let tmp_name = format!("{CACHE_FILENAME}.{}.{seq}.tmp", std::process::id());
    let tmp_path = cache_path.with_file_name(tmp_name);

    let write_res = (|| -> std::io::Result<()> {
        use std::io::Write;
        let mut file = fs::File::create(&tmp_path)?;
        file.write_all(serialized.as_bytes())?;
        file.sync_all()
    })();

    if let Err(e) = write_res {
        let _ = fs::remove_file(&tmp_path);
        return Err(FxError::Storage(format!("Error escribiendo caché temporal: {e}")));
    }

    if let Err(e) = fs::rename(&tmp_path, cache_path) {
        let _ = fs::remove_file(&tmp_path);
        return Err(FxError::Storage(format!("Error actualizando archivo de caché: {e}")));
    }

    let (modified, len) = fs::metadata(cache_path)
        .map(|m| (m.modified().ok(), m.len()))
        .unwrap_or((None, serialized.len() as u64));

    mem_caches.insert(
        cache_path.to_path_buf(),
        MemoryCacheSnapshot {
            modified,
            len,
            entries: pruned,
        },
    );

    Ok(())
}

pub struct RateRepository<'a, F>
where
    F: Fn(&str, &str) -> Result<crate::client::ApiRateResponse, FxError>,
{
    cache_path: PathBuf,
    fetcher: &'a F,
}

fn canonical_cache_path(cache_dir: &Path) -> PathBuf {
    if let Ok(canon) = fs::canonicalize(cache_dir) {
        return canon.join(CACHE_FILENAME);
    }
    // Si el directorio aún no existe, canonicalizar el ancestro más cercano evita
    // que `mem_caches` use una clave distinta antes y después de `create_dir_all`.
    let mut missing = Vec::new();
    let mut probe = cache_dir;
    while !probe.exists() {
        if let Some(name) = probe.file_name() {
            missing.push(name);
        }
        match probe.parent() {
            Some(parent) if parent != probe => probe = parent,
            _ => break,
        }
    }
    let mut resolved = fs::canonicalize(probe).unwrap_or_else(|_| probe.to_path_buf());
    for part in missing.into_iter().rev() {
        resolved.push(part);
    }
    resolved.join(CACHE_FILENAME)
}

impl<'a, F> RateRepository<'a, F>
where
    F: Fn(&str, &str) -> Result<crate::client::ApiRateResponse, FxError>,
{
    pub fn new(cache_dir: &Path, fetcher: &'a F) -> Self {
        Self {
            cache_path: canonical_cache_path(cache_dir),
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

        let stale_candidate = {
            let mut guard = cache_mutex().lock().unwrap_or_else(|e| e.into_inner());
            let cache_map = read_cache_map_locked(&self.cache_path, &mut guard);
            let existing = cache_map.get(&pair_key).cloned();
            if !force_refresh {
                if let Some(ref entry) = existing {
                    if !is_entry_expired(entry.fetched_at, now_secs) {
                        return Ok(RateOutcome {
                            entry: entry.clone(),
                            status: CacheStatus::Cached,
                            warning: None,
                        });
                    }
                }
            }
            existing
        };

        // La petición HTTP ocurre fuera del Mutex para no bloquear lecturas ni otros pares.
        match (self.fetcher)(&base_code, &quote_code) {
            Ok(fresh) => {
                if fresh.base != base_code || fresh.quote != quote_code {
                    return Err(FxError::Parse(format!(
                        "Par inesperado en respuesta: se pidió {base_code}/{quote_code} y llegó {}/{}",
                        fresh.base, fresh.quote
                    )));
                }
                let valid_date = validate_reference_date(&fresh.date)?;
                let valid_rate = validate_rate_bounds(fresh.rate)?;
                let entry = CachedRateEntry {
                    base: fresh.base,
                    quote: fresh.quote,
                    rate: valid_rate,
                    date: valid_date,
                    fetched_at: now_secs,
                };
                let mut guard = cache_mutex().lock().unwrap_or_else(|e| e.into_inner());
                let mut cache_map = read_cache_map_locked(&self.cache_path, &mut guard);
                cache_map.insert(pair_key, entry.clone());
                write_cache_map_locked(&self.cache_path, &cache_map, &mut guard)?;
                Ok(RateOutcome {
                    entry,
                    status: CacheStatus::Updated,
                    warning: None,
                })
            }
            Err(err) => {
                if is_offline_or_transient_error(&err) {
                    if let Some(stale) = stale_candidate {
                        Ok(RateOutcome {
                            entry: stale,
                            status: CacheStatus::OfflineStale,
                            warning: Some(err.to_string()),
                        })
                    } else {
                        Err(FxError::NoOfflineCache(pair_key))
                    }
                } else {
                    Err(err)
                }
            }
        }
    }
}

pub fn get_rate_with_default_client(
    cache_dir: &Path,
    base: &str,
    quote: &str,
    force_refresh: bool,
    now_secs: u64,
) -> Result<RateOutcome, FxError> {
    let client = FrankfurterClient::shared();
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
    let cache_path = canonical_cache_path(cache_dir);
    let map = {
        let mut guard = cache_mutex().lock().unwrap_or_else(|e| e.into_inner());
        read_cache_map_locked(&cache_path, &mut guard)
    };

    let mut items: Vec<CachedRateSummary> = map
        .into_iter()
        .map(|(pair_key, entry)| {
            let expired = is_entry_expired(entry.fetched_at, now_secs);
            let remaining = ttl_remaining_seconds(entry.fetched_at, now_secs);
            CachedRateSummary {
                pair_key,
                base: entry.base,
                quote: entry.quote,
                rate: crate::decimal::format_rate(entry.rate),
                date: entry.date,
                fetched_at: entry.fetched_at,
                ttl_remaining_seconds: remaining,
                is_expired: expired,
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
    fn falls_back_to_stale_cache_when_offline_and_propagates_404() {
        let dir = temp_dir("offline_stale");
        let mode = Cell::new(0u8);
        let fetcher = |b: &str, q: &str| match mode.get() {
            0 => Ok(ApiRateResponse {
                date: "2026-12-15".to_string(),
                base: b.to_string(),
                quote: q.to_string(),
                rate: Decimal::from_str("19.85").unwrap(),
            }),
            1 => Err(FxError::Network("sin internet".to_string())),
            _ => Err(FxError::HttpStatus(404)),
        };

        let repo = RateRepository::new(&dir, &fetcher);
        let initial = repo.get_rate("USD", "MXN", false, 1_000).unwrap();
        assert_eq!(initial.status, CacheStatus::Updated);

        mode.set(1);
        let stale = repo.get_rate("USD", "MXN", false, 10_000).unwrap();
        assert_eq!(stale.status, CacheStatus::OfflineStale);
        assert_eq!(stale.entry.date, "2026-12-15");
        assert_eq!(stale.entry.rate.to_string(), "19.85");

        mode.set(2);
        let http_404 = repo.get_rate("USD", "MXN", false, 10_000);
        assert_eq!(http_404, Err(FxError::HttpStatus(404)));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn skips_single_corrupt_entry_and_keeps_valid_ones() {
        let content = r#"{
            "EUR_USD": {"base":"EUR","quote":"USD","rate":"1.05","date":"2026-12-15","fetched_at":1000},
            "GBP_JPY": {"base":"GBP","quote":"JPY","rate":"not-a-number","date":"2026-12-15","fetched_at":1000},
            "BAD_KEY": {"base":"USD","quote":"MXN","rate":"20.0","date":"2026-12-15","fetched_at":1000}
        }"#;
        let parsed = parse_cache_entries_lenient(content);
        assert_eq!(parsed.len(), 1);
        assert!(parsed.contains_key("EUR_USD"));
    }

    #[test]
    fn expires_entry_when_system_clock_moves_backward() {
        assert!(!is_entry_expired(1_030, 1_000));
        assert!(is_entry_expired(1_061, 1_000));
        assert_eq!(ttl_remaining_seconds(1_061, 1_000), 0);
    }
}
