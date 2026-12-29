package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateFieldLocationRequest;
import com.atleta.demo.dto.request.UpdateFieldLocationRequest;
import com.atleta.demo.dto.response.FieldLocationResponse;
import com.atleta.demo.dto.response.FieldLocationPageResponse;
import com.atleta.demo.entity.FieldLocation;
import com.atleta.demo.repository.FieldLocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class FieldLocationService {

    private final FieldLocationRepository fieldLocationRepository;

    public FieldLocationService(FieldLocationRepository fieldLocationRepository) {
        this.fieldLocationRepository = fieldLocationRepository;
    }

    @Transactional(readOnly = true)
    public List<FieldLocationResponse> getFieldLocations(String ciudad, Boolean soloActivas) {
        List<FieldLocation> locations;
        boolean activeOnly = soloActivas == null || soloActivas;

        if (ciudad != null && !ciudad.isBlank()) {
            locations = activeOnly
                    ? fieldLocationRepository.findByCiudadIgnoreCaseAndActivoTrueAndOsmIdIsNullOrderByNombreAsc(ciudad.trim())
                    : fieldLocationRepository.findByCiudadIgnoreCaseAndOsmIdIsNullOrderByNombreAsc(ciudad.trim());
        } else {
            locations = activeOnly
                    ? fieldLocationRepository.findByActivoTrueAndOsmIdIsNullOrderByCiudadAscNombreAsc()
                    : fieldLocationRepository.findByOsmIdIsNullOrderByCiudadAscNombreAsc();
        }

        return locations.stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public FieldLocationPageResponse searchCatalog(String query, String ciudad, Boolean soloActivas, int page, int size) {
        if (page < 0 || page > 1000 || size < 1 || size > 50) {
            throw new IllegalArgumentException("Paginación fuera de rango.");
        }
        String term = normalize(query).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        var result = fieldLocationRepository.searchCatalog(term, normalize(ciudad),
                soloActivas == null || soloActivas, PageRequest.of(page, size));
        return new FieldLocationPageResponse(result.getContent().stream().map(this::toResponse).toList(),
                page, size, result.hasNext());
    }

    @Transactional(readOnly = true)
    public Optional<FieldLocationResponse> getFieldLocation(Long id) {
        return fieldLocationRepository.findById(id).map(this::toResponse);
    }

    private static final double EARTH_RADIUS_M = 6371000.0;
    private static final double SEARCH_RADIUS_M = 120.0;

    @Transactional(readOnly = true)
    public Optional<FieldLocationResponse> getNearestField(double lat, double lng) {
        // Bound the SQL candidate set geographically; exact distance is measured afterwards.
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || Math.abs(lat) > 90 || Math.abs(lng) > 180) {
            throw new IllegalArgumentException("Coordenadas inválidas.");
        }
        double angle = SEARCH_RADIUS_M / EARTH_RADIUS_M;
        double latDelta = Math.toDegrees(angle) + 1e-8;
        double minLat = Math.max(-90, lat - latDelta);
        double maxLat = Math.min(90, lat + latDelta);
        double minLng = -180, maxLng = 180;
        boolean wrap = false;
        if (minLat > -90 && maxLat < 90) {
            double lngDelta = Math.toDegrees(Math.asin(
                    Math.min(1.0, Math.sin(angle) / Math.cos(Math.toRadians(lat))))) + 1e-8;
            minLng = lng - lngDelta;
            maxLng = lng + lngDelta;
            if (minLng < -180) { minLng += 360; wrap = true; }
            if (maxLng > 180) { maxLng -= 360; wrap = true; }
        }
        return fieldLocationRepository.findNearbyCandidates(BigDecimal.valueOf(minLat), BigDecimal.valueOf(maxLat),
                        BigDecimal.valueOf(minLng), BigDecimal.valueOf(maxLng), wrap).stream()
                .map(field -> new DistanceCandidate(field, distanceMeters(lat, lng, field)))
                .filter(item -> item.distance <= SEARCH_RADIUS_M)
                .min(Comparator.comparingDouble(DistanceCandidate::distance)
                        .thenComparing(item -> item.field.getId()))
                .map(item -> toResponse(item.field));
    }

    private record DistanceCandidate(FieldLocation field, double distance) {}

    private static double distanceMeters(double lat, double lng, FieldLocation field) {
        double lat2 = field.getLatitud().doubleValue();
        double lng2 = field.getLongitud().doubleValue();
        double sinLat = Math.sin(Math.toRadians(lat2 - lat) / 2);
        double sinLng = Math.sin(Math.toRadians(lng2 - lng) / 2);
        double a = sinLat * sinLat + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(Math.min(1, Math.max(0, a))));
    }

    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
    }

    public FieldLocationResponse createFieldLocation(CreateFieldLocationRequest request, UUID creatorUuid) {
        FieldLocation location = new FieldLocation(
                request.getNombre().trim(),
                request.getDireccion().trim(),
                request.getCiudad().trim(),
                request.getLatitud(),
                request.getLongitud(),
                request.getActivo()
        );

        location.setCreatorUuid(creatorUuid);

        return toResponse(fieldLocationRepository.save(location));
    }

    public FieldLocationResponse updateFieldLocation(Long id, UpdateFieldLocationRequest request, UUID actorUuid) {
        FieldLocation location = fieldLocationRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Cancha no encontrada: " + id));

        if (actorUuid == null || !actorUuid.equals(location.getCreatorUuid())) {
            throw new AccessDeniedException("Solo el creador puede editar esta cancha");
        }

        location.setNombre(request.getNombre().trim());
        location.setDireccion(request.getDireccion().trim());
        location.setCiudad(request.getCiudad().trim());
        location.setLatitud(request.getLatitud());
        location.setLongitud(request.getLongitud());
        location.setActivo(request.getActivo());

        return toResponse(fieldLocationRepository.save(location));
    }

    private FieldLocationResponse toResponse(FieldLocation location) {
        FieldLocationResponse response = new FieldLocationResponse(
                location.getId(),
                location.getNombre(),
                location.getDireccion(),
                location.getCiudad(),
                location.getLatitud(),
                location.getLongitud(),
                location.getActivo(),
                location.getCreatedAt(),
                location.getUpdatedAt()
        );
        if (location.getOsmId() != null) {
            String sourceId = location.getOsmType() + "/" + location.getOsmId();
            response.describeProvenance("OSM", sourceId, "https://www.openstreetmap.org/" + sourceId,
                    location.getOsmSourceDate(), "LISTED_NOT_VERIFIED", location.getOsmAccess());
        } else if (location.getCreatorUuid() != null) {
            response.describeProvenance("COMMUNITY", null, null, null, "USER_ADDED", "UNKNOWN");
        } else {
            response.describeProvenance("LEGACY", null, null, null, "UNKNOWN", "UNKNOWN");
        }
        return response;
    }
}
