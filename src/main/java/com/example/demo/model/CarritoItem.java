package com.example.demo.model;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "carrito_items", uniqueConstraints = @UniqueConstraint(columnNames = {"owner_key", "producto_id"}))
public class CarritoItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_key", nullable = false, length = 100)
    private String ownerKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "producto_id", nullable = true, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Producto producto;

    @Column(name = "tipo_articulo", nullable = false, length = 20)
    private String tipoArticulo = "PRODUCTO";

    @Column(name = "monto_tarjeta", precision = 12, scale = 2)
    private BigDecimal montoTarjeta;

    @Column(nullable = false)
    private Integer cantidad = 1;

    public CarritoItem() {}
    public Long getId(){return id;} public void setId(Long id){this.id=id;}
    public String getOwnerKey(){return ownerKey;} public void setOwnerKey(String ownerKey){this.ownerKey=ownerKey;}
    public Producto getProducto(){return producto;} public void setProducto(Producto producto){this.producto=producto;}
    public String getTipoArticulo(){return tipoArticulo;} public void setTipoArticulo(String tipoArticulo){this.tipoArticulo=tipoArticulo;}
    public BigDecimal getMontoTarjeta(){return montoTarjeta;} public void setMontoTarjeta(BigDecimal montoTarjeta){this.montoTarjeta=montoTarjeta;}
    public Integer getCantidad(){return cantidad;} public void setCantidad(Integer cantidad){this.cantidad=cantidad;}
    @Transient public boolean isTarjetaRegalo(){return "TARJETA_REGALO".equalsIgnoreCase(tipoArticulo);}
}
