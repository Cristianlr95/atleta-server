package com.atleta.demo.controller;

import com.atleta.demo.dto.request.CreateFieldLocationRequest;
import com.atleta.demo.dto.request.UpdateFieldLocationRequest;
import com.atleta.demo.dto.response.FieldLocationResponse;
import com.atleta.demo.dto.response.FieldLocationPageResponse;
import com.atleta.demo.service.FieldLocationService;
import com.atleta.demo.security.AuthenticatedUserUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/fields")
@Tag(name = "Canchas", description = "Catalogo de canchas con coordenadas para mapa")
public class FieldLocationController {

    private final FieldLocationService fieldLocationService;

    public FieldLocationController(FieldLocationService fieldLocationService) {
        this.fieldLocationService = fieldLocationService;
    }

    @GetMapping
    @Operation(summary = "Listar canchas", description = "Compatibilidad anterior: lista canchas propias y legadas. Para el catálogo nacional use /search.")
    public ResponseEntity<List<FieldLocationResponse>> getFieldLocations(
            @RequestParam(required = false) String ciudad,
            @RequestParam(required = false) Boolean soloActivas) {

        return ResponseEntity.ok(fieldLocationService.getFieldLocations(ciudad, soloActivas));
    }

    @GetMapping("/search")
    @Operation(summary = "Buscar canchas paginadas", description = "Catálogo nacional; no confirma disponibilidad para reservar.")
    public ResponseEntity<FieldLocationPageResponse> searchCatalog(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String ciudad,
            @RequestParam(required = false) Boolean soloActivas,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if ((q != null && q.length() > 160) || (ciudad != null && ciudad.length() > 120)
                || page < 0 || page > 1000 || size < 1 || size > 50) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(fieldLocationService.searchCatalog(q, ciudad, soloActivas, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Consultar cancha por ID", description = "Incluye referencias históricas a canchas inactivas.")
    public ResponseEntity<FieldLocationResponse> getFieldLocation(@PathVariable Long id) {
        return fieldLocationService.getFieldLocation(id).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/nearby")
    @Operation(summary = "Resolver cancha próxima a coordenadas", description = "Máximo 120 metros; sin garantía de acceso o reserva.")
    public ResponseEntity<FieldLocationResponse> nearestField(@RequestParam double lat, @RequestParam double lng) {
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || Math.abs(lat) > 90 || Math.abs(lng) > 180) {
            return ResponseEntity.badRequest().build();
        }
        return fieldLocationService.getNearestField(lat, lng).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Crear cancha", description = "Crea una nueva cancha con direccion y coordenadas")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "Cancha creada"),
            @ApiResponse(responseCode = "400", description = "Datos invalidos"),
            @ApiResponse(responseCode = "409", description = "Cancha duplicada")
    })
    public ResponseEntity<FieldLocationResponse> createFieldLocation(@Valid @RequestBody CreateFieldLocationRequest request,
                                                                      @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(fieldLocationService.createFieldLocation(request, AuthenticatedUserUtils.currentUserUuid(jwt)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Editar cancha", description = "Edita una cancha existente por id")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Cancha editada"),
            @ApiResponse(responseCode = "400", description = "Datos invalidos"),
            @ApiResponse(responseCode = "404", description = "Cancha no encontrada")
    })
    public ResponseEntity<FieldLocationResponse> updateFieldLocation(
            @PathVariable Long id,
            @Valid @RequestBody UpdateFieldLocationRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        try {
            return ResponseEntity.ok(fieldLocationService.updateFieldLocation(id, request, AuthenticatedUserUtils.currentUserUuid(jwt)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }
}
