use thiserror::Error;

#[derive(Debug, Error, Clone, PartialEq, Eq)]
pub enum FxError {
    #[error("Código de divisa inválido: {0}")]
    InvalidCurrency(String),

    #[error("Monto inválido: {0}")]
    InvalidAmount(String),

    #[error("Error de red al consultar Frankfurter v2: {0}")]
    Network(String),

    #[error("Respuesta HTTP inesperada ({0}) de Frankfurter v2")]
    HttpStatus(u16),

    #[error("Error al parsear respuesta o caché JSON: {0}")]
    Parse(String),

    #[error("Error de almacenamiento local: {0}")]
    Storage(String),

    #[error("Sin conexión y sin tasa guardada para el par {0}")]
    NoOfflineCache(String),
}

impl FxError {
    pub fn code(&self) -> &'static str {
        match self {
            FxError::InvalidCurrency(_) => "INVALID_CURRENCY",
            FxError::InvalidAmount(_) => "INVALID_AMOUNT",
            FxError::Network(_) => "NETWORK_ERROR",
            FxError::HttpStatus(_) => "HTTP_STATUS",
            FxError::Parse(_) => "PARSE_ERROR",
            FxError::Storage(_) => "STORAGE_ERROR",
            FxError::NoOfflineCache(_) => "NO_OFFLINE_CACHE",
        }
    }
}
