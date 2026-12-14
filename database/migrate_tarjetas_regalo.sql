USE yakarta;

-- Tarjetas regalo internas de LEVEL-UP.
-- Ejecuta este script en la base yakarta antes de utilizar los endpoints nuevos.
-- Los IDs de comprador/canjeador se guardan como referencias lógicas a usuarios.id.
-- Las compras descuentan saldo de la cuenta y el canje abona el importe al saldo del usuario.

CREATE TABLE IF NOT EXISTS tarjetas_regalo (
    id BIGINT NOT NULL AUTO_INCREMENT,
    codigo VARCHAR(32) NOT NULL,
    monto DECIMAL(12,2) NOT NULL,
    estado VARCHAR(20) NOT NULL DEFAULT 'ACTIVA',
    comprador_id BIGINT NOT NULL,
    canjeado_por_id BIGINT NULL,
    fecha_compra DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_canje DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tarjetas_regalo_codigo (codigo),
    KEY idx_tarjetas_regalo_comprador (comprador_id),
    KEY idx_tarjetas_regalo_canjeado_por (canjeado_por_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
