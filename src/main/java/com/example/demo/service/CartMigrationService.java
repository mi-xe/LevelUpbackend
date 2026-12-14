package com.example.demo.service;

import com.example.demo.model.CarritoItem;
import com.example.demo.repository.CarritoItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CartMigrationService {
    private final CarritoItemRepository carrito;

    public CartMigrationService(CarritoItemRepository carrito) {
        this.carrito = carrito;
    }

    @Transactional
    public void mergeAnonymousCart(String anonymousOwner, String userOwner) {
        List<CarritoItem> items = carrito.findByOwnerKey(anonymousOwner);
        for (CarritoItem item : items) {
            // Las tarjetas regalo son líneas digitales y no tienen Producto asociado.
            // Se migran por denominación para evitar acceder a item.getProducto() == null.
            if (item.isTarjetaRegalo()) {
                List<CarritoItem> existingGiftCards = carrito.findAllByOwnerKeyAndTipoArticuloAndMontoTarjetaOrderByIdAsc(
                        userOwner, "TARJETA_REGALO", item.getMontoTarjeta());
                int remaining = item.getCantidad() == null ? 0 : item.getCantidad();
                for (CarritoItem current : existingGiftCards) {
                    int currentQuantity = current.getCantidad() == null ? 0 : current.getCantidad();
                    int room = Math.max(0, 10 - currentQuantity);
                    int transfer = Math.min(room, remaining);
                    if (transfer > 0) {
                        current.setCantidad(currentQuantity + transfer);
                        carrito.save(current);
                        remaining -= transfer;
                    }
                    if (remaining == 0) break;
                }
                if (remaining > 0) {
                    // Mantiene cualquier excedente como otra línea (máximo 10 por línea)
                    // en lugar de descartar silenciosamente tarjetas del carrito anónimo.
                    item.setCantidad(remaining);
                    item.setOwnerKey(userOwner);
                    carrito.save(item);
                } else {
                    carrito.delete(item);
                }
                continue;
            }

            var existing = carrito.findByOwnerKeyAndProductoId(userOwner, item.getProducto().getId());
            if (existing.isPresent()) {
                CarritoItem current = existing.get();
                current.setCantidad(current.getCantidad() + item.getCantidad());
                carrito.save(current);
                carrito.delete(item);
            } else {
                item.setOwnerKey(userOwner);
                carrito.save(item);
            }
        }
    }
}
