USE yakarta;

-- LEVEL-UP: permite incluir tarjetas de regalo digitales como líneas del carrito.
-- Los códigos no se crean en este punto: se crean al confirmar un pedido.

-- Mantiene el tipo SQL original de producto_id y solo cambia su nulabilidad,
-- ya que las líneas TARJETA_REGALO no apuntan a productos físicos.
SET @product_id_type = (
    SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'carrito_items' AND COLUMN_NAME = 'producto_id'
);
SET @sql = IF(@product_id_type IS NULL, 'SELECT 1',
    CONCAT('ALTER TABLE carrito_items MODIFY COLUMN producto_id ', @product_id_type, ' NULL'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- También permite líneas digitales en los detalles del pedido, que no apuntan
-- a un producto físico. Se conserva el tipo original de producto_id.
SET @order_product_id_type = (
    SELECT COLUMN_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pedido_detalles' AND COLUMN_NAME = 'producto_id'
);
SET @sql = IF(@order_product_id_type IS NULL, 'SELECT 1',
    CONCAT('ALTER TABLE pedido_detalles MODIFY COLUMN producto_id ', @order_product_id_type, ' NULL'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'carrito_items' AND COLUMN_NAME = 'tipo_articulo') = 0,
    'ALTER TABLE carrito_items ADD COLUMN tipo_articulo VARCHAR(20) NOT NULL DEFAULT ''PRODUCTO''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'carrito_items' AND COLUMN_NAME = 'monto_tarjeta') = 0,
    'ALTER TABLE carrito_items ADD COLUMN monto_tarjeta DECIMAL(12,2) NULL', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pedido_detalles' AND COLUMN_NAME = 'tipo_articulo') = 0,
    'ALTER TABLE pedido_detalles ADD COLUMN tipo_articulo VARCHAR(20) NOT NULL DEFAULT ''PRODUCTO''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tarjetas_regalo' AND COLUMN_NAME = 'pedido_id') = 0,
    'ALTER TABLE tarjetas_regalo ADD COLUMN pedido_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tarjetas_regalo' AND COLUMN_NAME = 'pedido_detalle_id') = 0,
    'ALTER TABLE tarjetas_regalo ADD COLUMN pedido_detalle_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tarjetas_regalo' AND INDEX_NAME = 'idx_tarjetas_regalo_pedido') = 0,
    'CREATE INDEX idx_tarjetas_regalo_pedido ON tarjetas_regalo (pedido_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tarjetas_regalo' AND INDEX_NAME = 'idx_tarjetas_regalo_pedido_detalle') = 0,
    'CREATE INDEX idx_tarjetas_regalo_pedido_detalle ON tarjetas_regalo (pedido_detalle_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
