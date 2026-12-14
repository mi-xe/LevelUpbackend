package com.example.demo.repository;

import com.example.demo.model.TarjetaRegalo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TarjetaRegaloRepository extends JpaRepository<TarjetaRegalo, Long> {
    boolean existsByCodigo(String codigo);

    List<TarjetaRegalo> findByComprador_IdOrderByFechaCompraDesc(Long compradorId);

    @Query(value = "SELECT * FROM tarjetas_regalo WHERE codigo = :codigo FOR UPDATE", nativeQuery = true)
    Optional<TarjetaRegalo> findByCodigoForUpdate(@Param("codigo") String codigo);
}
