package com.example.demo.controller;

import com.example.demo.model.TarjetaRegalo;
import com.example.demo.model.Usuario;
import com.example.demo.repository.TarjetaRegaloRepository;
import com.example.demo.repository.UsuarioRepository;
import com.example.demo.service.SessionAuth;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tarjetas-regalo")
public class TarjetaRegaloController {
    private static final List<BigDecimal> DENOMINACIONES = List.of(
            new BigDecimal("5000"),
            new BigDecimal("10000"),
            new BigDecimal("20000"),
            new BigDecimal("50000"),
            new BigDecimal("100000")
    );
    private static final char[] CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TarjetaRegaloRepository tarjetas;
    private final UsuarioRepository usuarios;
    private final SessionAuth auth;

    public TarjetaRegaloController(TarjetaRegaloRepository tarjetas, UsuarioRepository usuarios, SessionAuth auth) {
        this.tarjetas = tarjetas;
        this.usuarios = usuarios;
        this.auth = auth;
    }

    public record PurchaseRequest(BigDecimal monto) {}
    public record RedeemRequest(String codigo) {}
    public record CatalogItem(BigDecimal monto, String nombre, String descripcion) {}
    public record UserSummary(Long id, String nombre, String email, String rol, BigDecimal saldo, String authProvider) {}
    public record GiftCardView(Long id, String codigo, BigDecimal monto, String estado,
                               LocalDateTime fechaCompra, LocalDateTime fechaCanje, String canjeadoPor) {}

    @GetMapping("/catalogo")
    public ResponseEntity<?> catalog() {
        List<CatalogItem> items = List.of(
                new CatalogItem(DENOMINACIONES.get(0), "Mini boost", "Un pequeño impulso para tu próxima compra."),
                new CatalogItem(DENOMINACIONES.get(1), "Player pack", "Ideal para regalar un juego indie o una oferta."),
                new CatalogItem(DENOMINACIONES.get(2), "Level-up pack", "Más opciones para ampliar tu colección."),
                new CatalogItem(DENOMINACIONES.get(3), "Pro gamer", "Un regalo para quienes siempre tienen algo en su lista."),
                new CatalogItem(DENOMINACIONES.get(4), "Ultimate gamer", "El regalo más completo de LEVEL-UP.")
        );
        return ResponseEntity.ok(items);
    }

    @GetMapping("/mis-tarjetas")
    @Transactional(readOnly = true)
    public ResponseEntity<?> myGiftCards(HttpSession session) {
        Usuario current = auth.currentUser(session);
        if (current == null) return unauthorized("Inicia sesión para ver tus tarjetas de regalo.");
        if (!isCustomer(current)) return forbidden("Esta sección está disponible para cuentas Cliente.");
        List<GiftCardView> result = tarjetas.findByComprador_IdOrderByFechaCompraDesc(current.getId())
                .stream().map(this::view).toList();
        return ResponseEntity.ok(result);
    }

    @PostMapping("/comprar")
    @Transactional
    public ResponseEntity<?> purchase(@RequestBody PurchaseRequest input, HttpSession session) {
        Usuario sessionUser = auth.currentUser(session);
        if (sessionUser == null) return unauthorized("Inicia sesión para comprar una tarjeta de regalo.");
        if (!isCustomer(sessionUser)) return forbidden("Solo las cuentas Cliente pueden comprar tarjetas de regalo.");
        if (input == null || input.monto() == null || DENOMINACIONES.stream().noneMatch(value -> value.compareTo(input.monto()) == 0)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Selecciona uno de los montos disponibles en el catálogo."));
        }

        Usuario buyer = usuarios.findByIdForUpdate(sessionUser.getId()).orElse(null);
        if (buyer == null) return unauthorized("La cuenta ya no está disponible. Vuelve a iniciar sesión.");
        if (!isCustomer(buyer)) return forbidden("Solo las cuentas Cliente pueden comprar tarjetas de regalo.");
        BigDecimal balance = buyer.getSaldo() == null ? BigDecimal.ZERO : buyer.getSaldo();
        BigDecimal amount = DENOMINACIONES.stream().filter(value -> value.compareTo(input.monto()) == 0).findFirst().orElseThrow();
        if (balance.compareTo(amount) < 0) {
            return ResponseEntity.status(402).body(Map.of(
                    "message", "No tienes saldo suficiente para comprar esta tarjeta.",
                    "saldoActual", balance,
                    "montoTarjeta", amount));
        }

        TarjetaRegalo card = new TarjetaRegalo();
        card.setCodigo(generateUniqueCode());
        card.setMonto(amount);
        card.setEstado("ACTIVA");
        card.setComprador(buyer);
        card.setFechaCompra(LocalDateTime.now());

        buyer.setSaldo(balance.subtract(amount));
        usuarios.saveAndFlush(buyer);
        TarjetaRegalo saved = tarjetas.saveAndFlush(card);

        return ResponseEntity.status(201).body(Map.of(
                "tarjeta", view(saved),
                "user", safeUser(buyer, session),
                "message", "Tarjeta de regalo creada correctamente. Guarda el código para canjearlo.",
                "saldoRestante", buyer.getSaldo()));
    }

    @PostMapping("/canjear")
    @Transactional
    public ResponseEntity<?> redeem(@RequestBody RedeemRequest input, HttpSession session) {
        Usuario sessionUser = auth.currentUser(session);
        if (sessionUser == null) return unauthorized("Inicia sesión para canjear una tarjeta de regalo.");
        if (!isCustomer(sessionUser)) return forbidden("Solo las cuentas Cliente pueden canjear tarjetas de regalo.");
        String code = input == null || input.codigo() == null ? "" : input.codigo().trim().toUpperCase().replaceAll("\\s+", "");
        if (code.isBlank() || code.length() > 32) {
            return ResponseEntity.badRequest().body(Map.of("message", "Introduce un código de tarjeta válido."));
        }

        TarjetaRegalo card = tarjetas.findByCodigoForUpdate(code).orElse(null);
        if (card == null) return ResponseEntity.status(404).body(Map.of("message", "No encontramos una tarjeta con ese código."));
        if (!"ACTIVA".equalsIgnoreCase(card.getEstado())) {
            return ResponseEntity.status(409).body(Map.of("message", "Esta tarjeta ya fue canjeada y no puede volver a utilizarse."));
        }

        Usuario beneficiary = usuarios.findByIdForUpdate(sessionUser.getId()).orElse(null);
        if (beneficiary == null) return unauthorized("La cuenta ya no está disponible. Vuelve a iniciar sesión.");
        if (!isCustomer(beneficiary)) return forbidden("Solo las cuentas Cliente pueden canjear tarjetas de regalo.");
        BigDecimal currentBalance = beneficiary.getSaldo() == null ? BigDecimal.ZERO : beneficiary.getSaldo();
        beneficiary.setSaldo(currentBalance.add(card.getMonto()));
        card.setEstado("CANJEADA");
        card.setCanjeadoPor(beneficiary);
        card.setFechaCanje(LocalDateTime.now());

        usuarios.saveAndFlush(beneficiary);
        TarjetaRegalo redeemed = tarjetas.saveAndFlush(card);
        return ResponseEntity.ok(Map.of(
                "tarjeta", view(redeemed),
                "user", safeUser(beneficiary, session),
                "message", "¡Tarjeta canjeada! El saldo se agregó a tu cuenta.",
                "saldoActual", beneficiary.getSaldo()));
    }

    private boolean isCustomer(Usuario user) {
        return user != null && "Cliente".equalsIgnoreCase(user.getRol());
    }

    private ResponseEntity<Map<String, String>> unauthorized(String message) {
        return ResponseEntity.status(401).body(Map.of("message", message));
    }

    private ResponseEntity<Map<String, String>> forbidden(String message) {
        return ResponseEntity.status(403).body(Map.of("message", message));
    }

    private UserSummary safeUser(Usuario user, HttpSession session) {
        Object provider = session.getAttribute(SessionAuth.AUTH_PROVIDER);
        String authProvider = provider instanceof String value ? value : SessionAuth.PROVIDER_YAKARTA;
        return new UserSummary(user.getId(), user.getNombre(), user.getEmail(), user.getRol(),
                user.getSaldo() == null ? BigDecimal.ZERO : user.getSaldo(), authProvider);
    }

    private GiftCardView view(TarjetaRegalo card) {
        String redeemedBy = card.getCanjeadoPor() == null ? null : card.getCanjeadoPor().getNombre();
        return new GiftCardView(card.getId(), card.getCodigo(), card.getMonto(), card.getEstado(),
                card.getFechaCompra(), card.getFechaCanje(), redeemedBy);
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            String code = "LUP-" + randomPart(4) + "-" + randomPart(4) + "-" + randomPart(4);
            if (!tarjetas.existsByCodigo(code)) return code;
        }
        throw new IllegalStateException("No se pudo generar un código único de tarjeta de regalo. Inténtalo de nuevo.");
    }

    private String randomPart(int length) {
        StringBuilder result = new StringBuilder(length);
        for (int i = 0; i < length; i++) result.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        return result.toString();
    }
}
