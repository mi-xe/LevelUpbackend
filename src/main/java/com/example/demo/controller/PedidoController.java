package com.example.demo.controller;

import com.example.demo.model.*;
import com.example.demo.repository.*;
import com.example.demo.service.SessionAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import jakarta.mail.MessagingException;
import com.example.demo.service.ReceiptEmailService;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.security.SecureRandom;
import java.util.*;

@RestController
@RequestMapping("/api/pedidos")
public class PedidoController {
    private static final Logger log = LoggerFactory.getLogger(PedidoController.class);
    private final PedidoRepository pedidos;
    private final UsuarioRepository usuarios;
    private final ProductoRepository productos;
    private final CarritoItemRepository carrito;
    private final DireccionRepository direcciones;
    private final TarjetaRegaloRepository tarjetasRegalo;
    private final SessionAuth auth;
    private static final List<BigDecimal> GIFT_CARD_AMOUNTS = List.of(new BigDecimal("5000"), new BigDecimal("10000"), new BigDecimal("20000"), new BigDecimal("50000"), new BigDecimal("100000"));
    private static final char[] GIFT_CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom GIFT_CODE_RANDOM = new SecureRandom();
    private final ReceiptEmailService receiptEmail;

    public PedidoController(PedidoRepository pedidos, UsuarioRepository usuarios, ProductoRepository productos,
                            CarritoItemRepository carrito, DireccionRepository direcciones,
                            TarjetaRegaloRepository tarjetasRegalo, SessionAuth auth, ReceiptEmailService receiptEmail) {
        this.pedidos = pedidos; this.usuarios = usuarios; this.productos = productos;
        this.carrito = carrito; this.direcciones = direcciones; this.tarjetasRegalo = tarjetasRegalo;
        this.auth = auth; this.receiptEmail = receiptEmail;
    }

    public record GiftCardCodeOut(Long id, String codigo, BigDecimal monto, String estado) {}
    public record LineaOut(Long productoId, String nombre, Integer cantidad, BigDecimal precio, String imagen,
                           String tipoArticulo, List<GiftCardCodeOut> tarjetasRegalo) {}
    public record DireccionOut(String nombre, String calle, String comuna, String telefono) {}
    public record PedidoOut(Long id, Long usuarioId, String usuarioEmail, LocalDate fecha, BigDecimal total,
                            String estado, List<LineaOut> productos, DireccionOut direccion) {}

    private BigDecimal effectivePrice(Producto product) {
        if (product == null || product.getPrecio() == null || product.getPrecio().compareTo(BigDecimal.ZERO) < 0) {
            return null;
        }
        return product.isEnOferta() && product.getPrecioOferta() != null
                && product.getPrecioOferta().compareTo(BigDecimal.ZERO) > 0
                && product.getPrecioOferta().compareTo(product.getPrecio()) < 0
                ? product.getPrecioOferta() : product.getPrecio();
    }

    private PedidoOut out(Pedido order) {
        List<LineaOut> lines = order.getProductos().stream()
                .map(d -> new LineaOut(
                        d.getProducto() == null ? null : d.getProducto().getId(),
                        d.getNombreProducto(), d.getCantidad(), d.getPrecioUnitario(),
                        d.getImagenProducto() != null ? d.getImagenProducto()
                                : (d.getProducto() == null ? null : d.getProducto().getImagen()),
                        d.getTipoArticulo(),
                        d.getTarjetasRegalo() == null ? List.of() : d.getTarjetasRegalo().stream()
                                .map(card -> new GiftCardCodeOut(card.getId(), card.getCodigo(), card.getMonto(), card.getEstado()))
                                .toList()
                )).toList();
        boolean hasAddress = order.getDireccionNombre() != null || order.getDireccionCalle() != null
                || order.getDireccionComuna() != null || order.getDireccionTelefono() != null;
        DireccionOut address = hasAddress ? new DireccionOut(order.getDireccionNombre(), order.getDireccionCalle(),
                order.getDireccionComuna(), order.getDireccionTelefono()) : null;
        Usuario owner = order.getUsuario();
        Long ownerId = owner == null ? null : owner.getId();
        String ownerEmail = owner == null ? order.getUsuarioEmail() : owner.getEmail();
        return new PedidoOut(order.getId(), ownerId, ownerEmail,
                order.getFecha(), order.getTotal(), order.getEstado(), lines, address);
    }

    @GetMapping @Transactional(readOnly = true)
    public ResponseEntity<?> all(HttpSession session) {
        Usuario user = auth.currentUser(session);
        if (user == null) return ResponseEntity.status(401).body(Map.of("message", "Inicia sesión para consultar tus compras."));
        List<Pedido> rows = "Administrador".equalsIgnoreCase(user.getRol())
                ? pedidos.findAll() : pedidos.findByUsuarioIdOrderByFechaDesc(user.getId());
        return ResponseEntity.ok(rows.stream().map(this::out).toList());
    }

    @GetMapping("/{id}") @Transactional(readOnly = true)
    public ResponseEntity<?> one(@PathVariable Long id, HttpSession session) {
        Usuario user = auth.currentUser(session);
        if (user == null) return ResponseEntity.status(401).body(Map.of("message", "Inicia sesión para consultar el pedido."));
        Pedido order = pedidos.findById(id).orElse(null);
        if (order == null) return ResponseEntity.notFound().build();
        if (!"Administrador".equalsIgnoreCase(user.getRol())
                && (order.getUsuario() == null || !order.getUsuario().getId().equals(user.getId())))
            return ResponseEntity.status(403).body(Map.of("message", "No tienes permiso para ver este pedido."));
        return ResponseEntity.ok(out(order));
    }

    public record StockOut(Long productoId, Integer stock) {}

    // El servidor calcula el total y descuenta inventario/saldo dentro de una única transacción.
    // Las tarjetas digitales se convierten en códigos activos solo después de guardar el pedido.
    @PostMapping @Transactional
    public ResponseEntity<?> create(HttpSession session) {
        Usuario sessionUser = auth.currentUser(session);
        if (sessionUser == null) return ResponseEntity.status(401).body(Map.of("message", "Inicia sesión para confirmar tu compra."));
        Usuario user = usuarios.findByIdForUpdate(sessionUser.getId()).orElse(null);
        if (user == null) return ResponseEntity.status(401).body(Map.of("message", "La cuenta ya no está disponible. Vuelve a iniciar sesión."));

        BigDecimal currentBalance = user.getSaldo() == null ? BigDecimal.ZERO : user.getSaldo();
        user.setSaldo(currentBalance);
        String owner = "USER:" + user.getId();
        List<CarritoItem> cart = new ArrayList<>(carrito.findByOwnerKey(owner));
        if (cart.isEmpty()) return ResponseEntity.badRequest().body(Map.of("message", "Tu carrito está vacío."));

        boolean containsGiftCards = cart.stream().anyMatch(CarritoItem::isTarjetaRegalo);
        boolean requiresShipping = cart.stream().anyMatch(item -> !item.isTarjetaRegalo());
        if (containsGiftCards && !"Cliente".equalsIgnoreCase(user.getRol())) {
            return ResponseEntity.status(403).body(Map.of("message", "Solo las cuentas Cliente pueden comprar tarjetas de regalo."));
        }

        Direccion address = requiresShipping ? direcciones.findByUsuarioId(user.getId()).orElse(null) : null;
        if (requiresShipping && address == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Antes de pagar debes guardar tus datos de despacho para los juegos físicos."));
        }

        cart.sort(Comparator.comparing((CarritoItem item) -> item.getProducto() == null ? Long.MAX_VALUE : item.getProducto().getId())
                .thenComparing(CarritoItem::getId));

        Map<Long, Producto> lockedProducts = new LinkedHashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CarritoItem item : cart) {
            int quantity = item.getCantidad() == null ? 0 : item.getCantidad();
            if (quantity < 1) return ResponseEntity.status(409).body(Map.of("message", "Hay una cantidad inválida en tu carrito."));

            if (item.isTarjetaRegalo()) {
                BigDecimal amount = item.getMontoTarjeta();
                boolean validAmount = amount != null && GIFT_CARD_AMOUNTS.stream().anyMatch(value -> value.compareTo(amount) == 0);
                if (item.getProducto() != null || !validAmount || quantity > 10) {
                    return ResponseEntity.status(409).body(Map.of("message", "Una tarjeta de regalo del carrito ya no es válida. Quítala y vuelve a agregarla."));
                }
                total = total.add(amount.multiply(BigDecimal.valueOf(quantity)));
                continue;
            }

            if (item.getProducto() == null || item.getProducto().getId() == null) {
                return ResponseEntity.status(409).body(Map.of("message", "Tu carrito contiene un juego que ya no está disponible. Quítalo y vuelve a intentar."));
            }
            Long productId = item.getProducto().getId();
            Producto product = productos.findByIdForUpdate(productId).orElse(null);
            if (product == null) return ResponseEntity.status(409).body(Map.of("message", "Uno de los productos ya no está disponible."));
            int available = product.getStock() == null ? 0 : product.getStock();
            if (available < quantity) {
                return ResponseEntity.status(409).body(Map.of(
                        "message", "Stock insuficiente para " + product.getNombre() + ". Stock disponible: " + available,
                        "productoId", product.getId(), "stockDisponible", available));
            }
            BigDecimal unitPrice = effectivePrice(product);
            if (unitPrice == null) return ResponseEntity.status(409).body(Map.of("message", "El precio de " + product.getNombre() + " no es válido. Contacta con la tienda."));
            lockedProducts.put(productId, product);
            total = total.add(unitPrice.multiply(BigDecimal.valueOf(quantity)));
        }

        boolean customer = "Cliente".equalsIgnoreCase(user.getRol());
        if (customer && currentBalance.compareTo(total) < 0) {
            return ResponseEntity.status(402).body(Map.of(
                    "message", "Saldo insuficiente. Tu saldo actual es $ " + currentBalance.toPlainString() + " CLP.",
                    "saldoActual", currentBalance, "totalCompra", total));
        }

        Pedido order = new Pedido();
        order.setUsuario(user); order.setUsuarioNombre(user.getNombre()); order.setUsuarioEmail(user.getEmail());
        order.setFecha(LocalDate.now()); order.setEstado("Entregado"); order.setTotal(total);
        if (address != null) {
            order.setDireccionNombre(address.getNombre()); order.setDireccionCalle(address.getCalle());
            order.setDireccionComuna(address.getComuna()); order.setDireccionTelefono(address.getTelefono());
        }

        List<StockOut> stockUpdated = new ArrayList<>();
        for (CarritoItem item : cart) {
            PedidoDetalle detail = new PedidoDetalle();
            detail.setPedido(order);
            detail.setCantidad(item.getCantidad());
            if (item.isTarjetaRegalo()) {
                detail.setProducto(null);
                detail.setTipoArticulo("TARJETA_REGALO");
                detail.setNombreProducto("Tarjeta de regalo LEVEL-UP " + formatClpShort(item.getMontoTarjeta()));
                detail.setPrecioUnitario(item.getMontoTarjeta());
                detail.setImagenProducto(null);
            } else {
                Producto product = lockedProducts.get(item.getProducto().getId());
                detail.setProducto(product);
                detail.setTipoArticulo("PRODUCTO");
                detail.setNombreProducto(product.getNombre());
                detail.setPrecioUnitario(effectivePrice(product));
                detail.setImagenProducto(product.getImagen());
                int remaining = product.getStock() - item.getCantidad();
                product.setStock(remaining);
                stockUpdated.add(new StockOut(product.getId(), remaining));
            }
            order.getProductos().add(detail);
        }

        if (customer) {
            user.setSaldo(currentBalance.subtract(total));
            usuarios.saveAndFlush(user);
        }
        if (!lockedProducts.isEmpty()) {
            productos.saveAll(lockedProducts.values());
            productos.flush();
        }

        // Guarda primero pedido y detalles para obtener sus IDs; los códigos nacen únicamente
        // después de que la transacción ya contiene el pedido confirmado.
        Pedido saved = pedidos.saveAndFlush(order);
        List<TarjetaRegalo> generatedCards = new ArrayList<>();
        for (PedidoDetalle detail : saved.getProductos()) {
            if (!"TARJETA_REGALO".equalsIgnoreCase(detail.getTipoArticulo())) continue;
            for (int index = 0; index < detail.getCantidad(); index++) {
                TarjetaRegalo card = new TarjetaRegalo();
                card.setCodigo(generateUniqueGiftCode());
                card.setMonto(detail.getPrecioUnitario());
                card.setEstado("ACTIVA");
                card.setComprador(user);
                card.setFechaCompra(LocalDateTime.now());
                card.setPedido(saved);
                card.setDetalle(detail);
                detail.getTarjetasRegalo().add(card);
                generatedCards.add(card);
            }
        }
        if (!generatedCards.isEmpty()) tarjetasRegalo.saveAllAndFlush(generatedCards);

        // Mantiene inventario, saldo, pedido, tarjetas generadas y borrado del carrito en la misma transacción.
        carrito.deleteAll(cart);
        carrito.flush();

        log.info("Pedido {} confirmado para usuario {}. Líneas: {}, tarjetas digitales: {}, total: {} CLP.",
                saved.getId(), user.getId(), cart.size(), generatedCards.size(), total);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order", out(saved));
        result.put("saldo", user.getSaldo() == null ? BigDecimal.ZERO : user.getSaldo());
        result.put("stockActualizado", stockUpdated);
        return ResponseEntity.status(201).body(result);
    }

    private String generateUniqueGiftCode() {
        for (int attempt = 0; attempt < 30; attempt++) {
            String code = "LUP-" + randomGiftPart(4) + "-" + randomGiftPart(4) + "-" + randomGiftPart(4);
            if (!tarjetasRegalo.existsByCodigo(code)) return code;
        }
        throw new IllegalStateException("No se pudo generar un código único para la tarjeta. Inténtalo nuevamente.");
    }

    private String randomGiftPart(int length) {
        StringBuilder value = new StringBuilder(length);
        for (int index = 0; index < length; index++) value.append(GIFT_CODE_ALPHABET[GIFT_CODE_RANDOM.nextInt(GIFT_CODE_ALPHABET.length)]);
        return value.toString();
    }

    private String formatClpShort(BigDecimal amount) {
        return "$" + amount.stripTrailingZeros().toPlainString();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id, HttpSession session) {
        if (!auth.isAdmin(session)) return ResponseEntity.status(403).body(Map.of("message", "Se requiere rol Administrador."));
        if (!pedidos.existsById(id)) return ResponseEntity.notFound().build();
        pedidos.deleteById(id); return ResponseEntity.noContent().build();
    }
    /** Sends a copy of the receipt to the verified Google address of the current session.
     * The frontend-generated PDF contains the same logo and product thumbnails shown to the customer.
     * The server never accepts a recipient address from the browser.
     */
    @PostMapping(value = "/{id}/boleta/email", consumes = "multipart/form-data")
    @Transactional(readOnly = true)
    public ResponseEntity<?> emailReceipt(@PathVariable Long id,
                                          @RequestParam("receipt") MultipartFile receipt,
                                          HttpSession session) {
        Usuario user = auth.currentUser(session);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Inicia sesión para enviar tu boleta."));
        }
        if (!auth.isGoogleAuthenticated(session)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "El envío por correo está disponible únicamente para sesiones iniciadas con Google."));
        }
        Pedido order = pedidos.findById(id).orElse(null);
        if (order == null) return ResponseEntity.notFound().build();
        if (order.getUsuario() == null || !order.getUsuario().getId().equals(user.getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "No puedes enviar la boleta de otro usuario."));
        }
        if (user.getEmail() == null || user.getEmail().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "La cuenta Google no tiene un correo registrado."));
        }
        if (receipt == null || receipt.isEmpty() || receipt.getSize() > 8L * 1024 * 1024) {
            return ResponseEntity.badRequest().body(Map.of("message", "El archivo de la boleta está vacío o supera 8 MB."));
        }
        try {
            byte[] pdf = receipt.getBytes();
            if (pdf.length < 5 || pdf[0] != '%' || pdf[1] != 'P' || pdf[2] != 'D' || pdf[3] != 'F' || pdf[4] != '-') {
                return ResponseEntity.badRequest().body(Map.of("message", "El archivo enviado no es una boleta PDF válida."));
            }
            ReceiptEmailService.SendResult sendResult = receiptEmail.sendReceipt(
                    user.getEmail(), user.getNombre(), order.getId(), order.getFecha(), pdf);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("acceptedBySmtp", true);
            response.put("recipient", sendResult.recipient());
            response.put("sender", sendResult.sender());
            response.put("messageId", sendResult.messageId() == null ? "" : sendResult.messageId());
            response.put("message", "El servidor SMTP aceptó el mensaje para " + sendResult.recipient()
                    + ". La aplicación no puede confirmar su llegada a Recibidos; revisa también Spam, Promociones y Todos los correos.");
            return ResponseEntity.ok(response);
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", ex.getMessage()));
        } catch (IOException | MessagingException | MailException ex) {
            String reference = UUID.randomUUID().toString();
            log.error("No se pudo enviar la boleta. reference={}, pedido={}, destinatario={}",
                    reference, id, user.getEmail(), ex);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "El servidor SMTP no confirmó el envío. Revisa la configuración de correo del backend.",
                            "reference", reference));
        }
    }

}
