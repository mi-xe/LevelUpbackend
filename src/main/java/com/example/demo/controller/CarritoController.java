package com.example.demo.controller;

import com.example.demo.model.CarritoItem;
import com.example.demo.model.Producto;
import com.example.demo.model.Usuario;
import com.example.demo.repository.CarritoItemRepository;
import com.example.demo.repository.ProductoRepository;
import com.example.demo.service.SessionAuth;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/carrito")
public class CarritoController {
    private static final List<BigDecimal> GIFT_CARD_AMOUNTS = List.of(
            new BigDecimal("5000"), new BigDecimal("10000"), new BigDecimal("20000"),
            new BigDecimal("50000"), new BigDecimal("100000")
    );
    private static final int MAX_GIFT_CARD_QUANTITY = 10;

    private final CarritoItemRepository carrito;
    private final ProductoRepository productos;
    private final SessionAuth auth;

    public CarritoController(CarritoItemRepository carrito, ProductoRepository productos, SessionAuth auth) {
        this.carrito = carrito; this.productos = productos; this.auth = auth;
    }

    public record CartInput(Long productoId, Integer cantidad) {}
    public record GiftCardCartInput(BigDecimal monto, Integer cantidad) {}
    public record CartLine(Long id, Long productoId, String nombre, BigDecimal precio, String imagen,
                           String categoria, boolean enOferta, BigDecimal precioOferta, Integer stock,
                           Integer cantidad, String tipoArticulo, BigDecimal montoTarjeta) {}

    private String ownerKey(HttpSession session) {
        Usuario user = auth.currentUser(session);
        if (user != null) return "USER:" + user.getId();
        // Preserve the anonymous cart owner across the session-ID rotation used by OAuth.
        String owner = (String) session.getAttribute(SessionAuth.ANONYMOUS_CART_OWNER);
        if (owner == null) {
            owner = "SESSION:" + session.getId();
            session.setAttribute(SessionAuth.ANONYMOUS_CART_OWNER, owner);
        }
        return owner;
    }

    private BigDecimal price(Producto p) {
        return p.isEnOferta() && p.getPrecioOferta() != null && p.getPrecioOferta().compareTo(BigDecimal.ZERO) > 0 && p.getPrecioOferta().compareTo(p.getPrecio()) < 0
                ? p.getPrecioOferta() : p.getPrecio();
    }

    @GetMapping @Transactional(readOnly = true)
    public List<CartLine> get(HttpSession session) {
        return carrito.findByOwnerKey(ownerKey(session)).stream().map(item -> {
            if (item.isTarjetaRegalo()) {
                BigDecimal amount = item.getMontoTarjeta();
                return new CartLine(item.getId(), null,
                        "Tarjeta de regalo LEVEL-UP " + formatAmount(amount), amount, null,
                        "Tarjetas de regalo", false, null, MAX_GIFT_CARD_QUANTITY,
                        item.getCantidad(), "TARJETA_REGALO", amount);
            }
            Producto p = item.getProducto();
            return new CartLine(item.getId(), p == null ? null : p.getId(), p == null ? "Producto no disponible" : p.getNombre(),
                    p == null ? BigDecimal.ZERO : price(p), p == null ? null : p.getImagen(),
                    p == null ? null : p.getCategoria(), p != null && p.isEnOferta(), p == null ? null : p.getPrecioOferta(),
                    p == null || p.getStock() == null ? 0 : p.getStock(), item.getCantidad(),
                    "PRODUCTO", null);
        }).toList();
    }

    @PostMapping @Transactional
    public ResponseEntity<?> add(@RequestBody CartInput input, HttpSession session) {
        if (input.productoId() == null) return ResponseEntity.badRequest().body(Map.of("message", "Selecciona un producto válido."));
        Producto p = productos.findById(input.productoId()).orElse(null);
        if (p == null) return ResponseEntity.notFound().build();
        int add = input.cantidad() == null ? 1 : input.cantidad();
        if (add < 1) return ResponseEntity.badRequest().body(Map.of("message", "La cantidad debe ser mayor que cero."));
        int available = p.getStock() == null ? 0 : p.getStock();
        if (available < 1) return ResponseEntity.status(409).body(Map.of("message", p.getNombre() + " está fuera de stock."));
        String owner = ownerKey(session);
        CarritoItem item = carrito.findByOwnerKeyAndProductoId(owner, p.getId()).orElseGet(() -> {
            CarritoItem fresh = new CarritoItem(); fresh.setOwnerKey(owner); fresh.setProducto(p);
            fresh.setTipoArticulo("PRODUCTO"); fresh.setCantidad(0); return fresh;
        });
        int next = item.getCantidad() + add;
        if (next > available)
            return ResponseEntity.status(409).body(Map.of("message", "No hay stock suficiente para " + p.getNombre() + ". Stock disponible: " + available));
        item.setCantidad(next); carrito.save(item);
        return ResponseEntity.ok(Map.of("message", "Producto agregado al carrito."));
    }

    /** Agrega una tarjeta digital al carrito; todavía no genera código ni descuenta saldo. */
    @PostMapping("/tarjetas-regalo") @Transactional
    public ResponseEntity<?> addGiftCard(@RequestBody GiftCardCartInput input, HttpSession session) {
        if (input == null || input.monto() == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Selecciona un monto de tarjeta válido."));
        }
        BigDecimal amount = GIFT_CARD_AMOUNTS.stream().filter(value -> value.compareTo(input.monto()) == 0).findFirst().orElse(null);
        if (amount == null) return ResponseEntity.badRequest().body(Map.of("message", "El monto seleccionado no corresponde a una tarjeta disponible."));
        int quantity = input.cantidad() == null ? 1 : input.cantidad();
        if (quantity < 1 || quantity > MAX_GIFT_CARD_QUANTITY) {
            return ResponseEntity.badRequest().body(Map.of("message", "Puedes agregar entre 1 y 10 tarjetas del mismo monto."));
        }

        String owner = ownerKey(session);
        List<CarritoItem> existing = carrito.findAllByOwnerKeyAndTipoArticuloAndMontoTarjetaOrderByIdAsc(
                owner, "TARJETA_REGALO", amount);
        int remaining = quantity;
        for (CarritoItem item : existing) {
            int current = item.getCantidad() == null ? 0 : item.getCantidad();
            int room = Math.max(0, MAX_GIFT_CARD_QUANTITY - current);
            int add = Math.min(room, remaining);
            if (add > 0) {
                item.setCantidad(current + add);
                carrito.save(item);
                remaining -= add;
            }
            if (remaining == 0) break;
        }
        while (remaining > 0) {
            int chunk = Math.min(MAX_GIFT_CARD_QUANTITY, remaining);
            CarritoItem fresh = new CarritoItem();
            fresh.setOwnerKey(owner);
            fresh.setProducto(null);
            fresh.setTipoArticulo("TARJETA_REGALO");
            fresh.setMontoTarjeta(amount);
            fresh.setCantidad(chunk);
            carrito.save(fresh);
            remaining -= chunk;
        }
        carrito.flush();
        return ResponseEntity.ok(Map.of("message", "Tarjeta agregada al carrito. El código se generará al confirmar el pedido."));
    }

    @PutMapping("/tarjetas-regalo/items/{itemId}") @Transactional
    public ResponseEntity<?> updateGiftCard(@PathVariable Long itemId, @RequestBody CartInput input, HttpSession session) {
        CarritoItem item = carrito.findByIdAndOwnerKey(itemId, ownerKey(session)).orElse(null);
        if (item == null || !item.isTarjetaRegalo()) return ResponseEntity.notFound().build();
        int quantity = input.cantidad() == null ? 1 : input.cantidad();
        if (quantity < 1 || quantity > MAX_GIFT_CARD_QUANTITY)
            return ResponseEntity.badRequest().body(Map.of("message", "Puedes tener entre 1 y 10 tarjetas del mismo monto."));
        item.setCantidad(quantity);
        carrito.save(item);
        return ResponseEntity.ok(Map.of("message", "Cantidad de tarjetas actualizada."));
    }

    @DeleteMapping("/tarjetas-regalo/items/{itemId}") @Transactional
    public ResponseEntity<?> removeGiftCard(@PathVariable Long itemId, HttpSession session) {
        CarritoItem item = carrito.findByIdAndOwnerKey(itemId, ownerKey(session)).orElse(null);
        if (item != null && item.isTarjetaRegalo()) carrito.delete(item);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/items/{productoId}") @Transactional
    public ResponseEntity<?> update(@PathVariable Long productoId, @RequestBody CartInput input, HttpSession session) {
        CarritoItem item = carrito.findByOwnerKeyAndProductoId(ownerKey(session), productoId).orElse(null);
        if (item == null || item.isTarjetaRegalo()) return ResponseEntity.notFound().build();
        int quantity = input.cantidad() == null ? 1 : input.cantidad();
        if (quantity < 1) return ResponseEntity.badRequest().body(Map.of("message", "La cantidad debe ser mayor que cero."));
        int available = item.getProducto().getStock() == null ? 0 : item.getProducto().getStock();
        if (quantity > available) return ResponseEntity.status(409).body(Map.of("message", "No hay stock suficiente. Stock disponible: " + available));
        item.setCantidad(quantity); carrito.save(item);
        return ResponseEntity.ok(Map.of("message", "Carrito actualizado."));
    }

    @DeleteMapping("/items/{productoId}") @Transactional
    public ResponseEntity<?> remove(@PathVariable Long productoId, HttpSession session) {
        carrito.findByOwnerKeyAndProductoId(ownerKey(session), productoId).ifPresent(carrito::delete);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping @Transactional
    public ResponseEntity<?> clear(HttpSession session) {
        carrito.deleteByOwnerKey(ownerKey(session));
        return ResponseEntity.noContent().build();
    }

    private static String formatAmount(BigDecimal amount) {
        return "$" + amount.stripTrailingZeros().toPlainString();
    }
}
