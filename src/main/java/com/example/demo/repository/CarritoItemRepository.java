package com.example.demo.repository;

import com.example.demo.model.CarritoItem;
import org.springframework.data.jpa.repository.JpaRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface CarritoItemRepository extends JpaRepository<CarritoItem, Long> {
    List<CarritoItem> findByOwnerKey(String ownerKey);
    Optional<CarritoItem> findByOwnerKeyAndProductoId(String ownerKey, Long productoId);
    List<CarritoItem> findAllByOwnerKeyAndTipoArticuloAndMontoTarjetaOrderByIdAsc(String ownerKey, String tipoArticulo, BigDecimal montoTarjeta);
    Optional<CarritoItem> findByIdAndOwnerKey(Long id, String ownerKey);
    void deleteByOwnerKey(String ownerKey);
    void deleteByProducto_Id(Long productoId);
}
