package com.atleta.demo.repository;

import com.atleta.demo.entity.FieldLocation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;

public interface FieldLocationRepository extends JpaRepository<FieldLocation, Long> {

    // Compatibility: old clients must not receive the entire OSM catalog.
    List<FieldLocation> findByCiudadIgnoreCaseAndOsmIdIsNullOrderByNombreAsc(String ciudad);
    List<FieldLocation> findByCiudadIgnoreCaseAndActivoTrueAndOsmIdIsNullOrderByNombreAsc(String ciudad);
    List<FieldLocation> findByActivoTrueAndOsmIdIsNullOrderByCiudadAscNombreAsc();
    List<FieldLocation> findByOsmIdIsNullOrderByCiudadAscNombreAsc();

    // Accent-insensitive literal search, including communes; stable order across pages.
    // '!' is the LIKE escape character; callers escape user input before binding.
    @Query(value = """
            SELECT f.* FROM field_locations f
            WHERE (:activeOnly = false OR f.activo = true)
              AND (:city = '' OR translate(lower(f.ciudad), 'áéíóúüñ', 'aeiouun') = :city)
              AND (:term = '' OR
                translate(lower(f.nombre), 'áéíóúüñ', 'aeiouun') LIKE CONCAT('%', :term, '%') ESCAPE '!'
                OR translate(lower(f.ciudad), 'áéíóúüñ', 'aeiouun') LIKE CONCAT('%', :term, '%') ESCAPE '!'
                OR translate(lower(f.direccion), 'áéíóúüñ', 'aeiouun') LIKE CONCAT('%', :term, '%') ESCAPE '!')
            ORDER BY f.ciudad ASC, f.nombre ASC, f.id ASC
            """, nativeQuery = true)
    Slice<FieldLocation> searchCatalog(@Param("term") String term, @Param("city") String city,
                                       @Param("activeOnly") boolean activeOnly, Pageable pageable);

    @Query("""
            SELECT f FROM FieldLocation f
            WHERE f.activo = true AND f.latitud BETWEEN :minLat AND :maxLat
              AND ((:wrap = false AND f.longitud BETWEEN :minLng AND :maxLng)
                OR (:wrap = true AND (f.longitud >= :minLng OR f.longitud <= :maxLng)))
            ORDER BY f.id ASC
            """)
    List<FieldLocation> findNearbyCandidates(@Param("minLat") BigDecimal minLat, @Param("maxLat") BigDecimal maxLat,
                                              @Param("minLng") BigDecimal minLng, @Param("maxLng") BigDecimal maxLng,
                                              @Param("wrap") boolean wrap);
}
