package com.atleta.demo.repository;

import com.atleta.demo.service.FieldLocationService;
import com.atleta.demo.dto.request.UpdateFieldLocationRequest;
import com.atleta.demo.dto.response.FieldLocationPageResponse;
import com.atleta.demo.dto.response.FieldLocationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class FieldCatalogIntegrationTest {
    @Autowired private FieldLocationService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mockMvc;

    @BeforeEach
    void fixture() {
        jdbc.update("""
            INSERT INTO field_locations(nombre,direccion,ciudad,latitud,longitud,activo,osm_type,osm_id,osm_source_date,osm_access)
            VALUES ('QA Cancha Ñorte','Ruta QA','QA Concepción',-36.82001,-73.05,TRUE,'way',79282310002,DATE '2026-01-01','PUBLIC')
            """);
        jdbc.update("""
            INSERT INTO field_locations(nombre,direccion,ciudad,latitud,longitud,activo,osm_type,osm_id,osm_source_date,osm_access)
            VALUES ('QA Cancha Sur','Ruta QA','QA Concepción',-36.8207,-73.05,TRUE,'node',79282310003,DATE '2026-01-01','UNKNOWN')
            """);
        jdbc.update("""
            INSERT INTO field_locations(nombre,direccion,ciudad,latitud,longitud,activo,creator_uuid)
            VALUES ('QA Cancha Local','Ruta QA','QA Concepción',-36.8300,-73.05,TRUE,?)
            """, UUID.randomUUID());
        jdbc.update("""
            INSERT INTO field_locations(nombre,direccion,ciudad,latitud,longitud,activo)
            VALUES ('QA Inactiva','Ruta QA','QA Concepción',-36.8,-73.08,FALSE)
            """);
        jdbc.update("""
            INSERT INTO field_locations(nombre,direccion,ciudad,latitud,longitud,activo)
            VALUES ('QA 100% Literal','Ruta QA','QA Santiago',-33.45,-70.66,TRUE)
            """);
    }

    @Test
    void searchesByAccentInsensitiveNameAndCommuneWithBoundedStablePages() {
        FieldLocationPageResponse first = service.searchCatalog("qa concepcion", null, true, 0, 2);
        FieldLocationPageResponse second = service.searchCatalog("qa concepción", null, true, 1, 2);
        assertThat(first.items()).hasSize(2);
        assertThat(first.hasMore()).isTrue();
        assertThat(second.items()).hasSize(1);
        assertThat(second.hasMore()).isFalse();
        assertThat(first.items()).extracting(FieldLocationResponse::getId)
                .doesNotContain(second.items().getFirst().getId());
        assertThat(service.searchCatalog("ñorte", "QA Concepcion", true, 0, 20).items())
                .extracting(FieldLocationResponse::getNombre).containsExactly("QA Cancha Ñorte");
        assertThat(service.searchCatalog("%", null, true, 0, 20).items())
                .extracting(FieldLocationResponse::getNombre).containsExactly("QA 100% Literal");
    }

    @Test
    void catalogProvenanceNeverClaimsReservationAndLegacyListExcludesOsm() {
        var osm = service.searchCatalog("ñorte", "QA Concepción", true, 0, 20).items().getFirst();
        assertThat(osm.getSource()).isEqualTo("OSM");
        assertThat(osm.getSourceId()).isEqualTo("way/79282310002");
        assertThat(osm.getSourceDate()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(osm.getAccess()).isEqualTo("PUBLIC");
        assertThat(osm.getVerification()).isEqualTo("LISTED_NOT_VERIFIED");
        assertThat(osm.getAvailability()).isEqualTo("UNKNOWN");
        assertThat(service.getFieldLocations("QA Concepción", true))
                .extracting(FieldLocationResponse::getNombre).containsExactly("QA Cancha Local");
        assertThat(service.getFieldLocation(osm.getId())).isPresent();
        assertThatThrownBy(() -> service.updateFieldLocation(osm.getId(), new UpdateFieldLocationRequest(), UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void httpContractKeepsAuthAndLimitsPageAndCoordinates() throws Exception {
        mockMvc.perform(get("/api/v1/fields/search")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/fields/nearby").param("lat", "0").param("lng", "0"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/fields/search").with(jwt()).param("q", "ñorte")
                        .param("ciudad", "QA Concepción"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].availability").value("UNKNOWN"))
                .andExpect(jsonPath("$.items[0].sourceUrl").value("https://www.openstreetmap.org/way/79282310002"));
        mockMvc.perform(get("/api/v1/fields/search").with(jwt()).param("size", "51"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fields/nearby").with(jwt()).param("lat", "91").param("lng", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fields/nearby").with(jwt()).param("lat", "0").param("lng", "0"))
                .andExpect(status().isNoContent());
    }

    @Test
    void nearestLookupUsesActualCoordinatesAndRejectsOutsideRadius() {
        assertThat(service.getNearestField(-36.82001, -73.05))
                .get().extracting(FieldLocationResponse::getNombre).isEqualTo("QA Cancha Ñorte");
        assertThat(service.getNearestField(-36.75, -73.00)).isEmpty();
        assertThatThrownBy(() -> service.getNearestField(Double.NaN, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
