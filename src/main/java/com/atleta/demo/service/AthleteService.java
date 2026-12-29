package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateAthleteRequest;
import com.atleta.demo.dto.response.AthleteResponse;
import com.atleta.demo.entity.Athlete;
import com.atleta.demo.repository.AthleteRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.RefreshSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio para la gestión de atletas.
 * Implementa la lógica de negocio para registro, autenticación y gestión de atletas.
 * 
 * Requisitos implementados:
 * - 1.1: UUID único como identificador principal
 * - 1.2: Email único en todo el sistema
 * - 1.3: Almacenamiento seguro del hash de contraseña
 * - 1.4: Registro automático de fecha de creación
 * - 1.5: Validación de nombre no vacío y formato válido
 */
@Service
@Transactional
public class AthleteService {

    private static final Logger logger = LoggerFactory.getLogger(AthleteService.class);

    private final AthleteRepository athleteRepository;
    private final PlayerProfileRepository playerProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final String unmatchedLoginHash;
    private final TeamService teamService;
    private final RefreshSessionRepository refreshSessionRepository;

    public AthleteService(
            AthleteRepository athleteRepository,
            PlayerProfileRepository playerProfileRepository,
            PasswordEncoder passwordEncoder,
            TeamService teamService,
            RefreshSessionRepository refreshSessionRepository
    ) {
        this.athleteRepository = athleteRepository;
        this.playerProfileRepository = playerProfileRepository;
        this.passwordEncoder = passwordEncoder;
        // Keep a password-hash check on missing/ambiguous/passwordless accounts, too.
        this.unmatchedLoginHash = passwordEncoder.encode(UUID.randomUUID().toString());
        this.teamService = teamService;
        this.refreshSessionRepository = refreshSessionRepository;
    }

    /**
     * Registra un nuevo atleta en el sistema.
     * 
     * @param request Datos del atleta a registrar
     * @return AthleteResponse con la información del atleta creado
     * @throws IllegalArgumentException si el email ya existe
     */
    public AthleteResponse registerAthlete(CreateAthleteRequest request) {
        logger.info("Registrando nuevo atleta con email: {}", request.getEmail());

        // Requisito 1.2: Validar que el email sea único
        if (athleteRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Ya existe un atleta con el email: " + request.getEmail());
        }

        // Requisito 1.3: Hashear la contraseña de forma segura
        String hashedPassword = passwordEncoder.encode(request.getPassword());

        // Crear nueva entidad Athlete
        // Requisito 1.1: UUID se genera automáticamente
        // Requisito 1.4: Fecha de creación se registra automáticamente
        // Requisito 1.5: Validación de nombre se hace en la entidad
        Athlete athlete = new Athlete(request.getEmail(), hashedPassword, request.getNombre(), request.getGenero());

        // Guardar en base de datos y forzar flush para asegurar que @CreationTimestamp funcione
        Athlete savedAthlete = athleteRepository.saveAndFlush(athlete);

        logger.info("Atleta registrado exitosamente con UUID: {}", savedAthlete.getAtletaUuid());

        return convertToResponse(savedAthlete);
    }

    /**
     * Busca un atleta por su UUID.
     * 
     * @param atletaUuid UUID del atleta
     * @return Optional con el atleta si existe
     */
    @Transactional(readOnly = true)
    public Optional<AthleteResponse> findByUuid(UUID atletaUuid) {
        logger.debug("Buscando atleta por UUID: {}", atletaUuid);
        
        return athleteRepository.findById(atletaUuid)
                .map(this::convertToResponse);
    }

    /**
     * Busca un atleta por su email.
     * 
     * @param email Email del atleta
     * @return Optional con el atleta si existe
     */
    @Transactional(readOnly = true)
    public Optional<AthleteResponse> findByEmail(String email) {
        logger.debug("Buscando atleta por email: {}", email);
        
        return athleteRepository.findByEmail(email)
                .map(this::convertToResponse);
    }

    /** Authenticates a password account through its email or an unambiguous sports alias. */
    @Transactional(readOnly = true)
    public Optional<AthleteResponse> authenticate(String identifier, String password) {
        return authenticateEntity(identifier, password).map(this::convertToResponse);
    }

    @Transactional(readOnly = true)
    public Optional<Athlete> authenticateEntity(String identifier, String password) {
        Optional<Athlete> candidate = resolveLoginIdentity(identifier)
                .filter(athlete -> athlete.getDeletedAt() == null)
                .filter(athlete -> athlete.getPasswordHash() != null && !athlete.getPasswordHash().isBlank());

        // Never try a provided password against more than one account or authenticate
        // an unavailable identity even if it happens to match the dummy hash.
        String hash = candidate.map(Athlete::getPasswordHash).orElse(unmatchedLoginHash);
        boolean matches = passwordEncoder.matches(password, hash);
        return matches ? candidate : Optional.empty();
    }

    private Optional<Athlete> resolveLoginIdentity(String identifier) {
        if (identifier == null) {
            return Optional.empty();
        }
        String value = identifier.strip();
        if (value.isEmpty() || value.codePointCount(0, value.length()) > 255) {
            return Optional.empty();
        }

        // Reserve '@' for the email namespace. Never fall back to a matching alias:
        // an email-shaped alias must not shadow an email account.
        if (value.indexOf('@') >= 0) {
            Optional<Athlete> exactEmail = athleteRepository.findByEmail(value);
            String canonicalEmail = value.toLowerCase(Locale.ROOT);
            return exactEmail.isPresent() || value.equals(canonicalEmail)
                    ? exactEmail
                    : athleteRepository.findByEmail(canonicalEmail);
        }

        if (value.codePointCount(0, value.length()) > 50) {
            return Optional.empty();
        }
        List<Athlete> matches = playerProfileRepository.findActiveAthletesForLoginAlias(
                value, PageRequest.of(0, 2));
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /**
     * Actualiza la información básica de un atleta.
     * 
     * @param atletaUuid UUID del atleta
     * @param nombre Nuevo nombre del atleta
     * @return AthleteResponse actualizado
     * @throws IllegalArgumentException si el atleta no existe
     */
    public AthleteResponse updateAthlete(UUID atletaUuid, String nombre) {
        logger.info("Actualizando atleta con UUID: {}", atletaUuid);

        Athlete athlete = athleteRepository.findById(atletaUuid)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró atleta con UUID: " + atletaUuid));

        // Requisito 1.5: Validar nombre no vacío
        if (nombre == null || nombre.trim().isEmpty()) {
            throw new IllegalArgumentException("El nombre no puede estar vacío");
        }

        athlete.setNombre(nombre.trim());
        Athlete updatedAthlete = athleteRepository.save(athlete);

        logger.info("Atleta actualizado exitosamente: {}", atletaUuid);

        return convertToResponse(updatedAthlete);
    }

    /**
     * Cambia la contraseña de un atleta.
     * 
     * @param atletaUuid UUID del atleta
     * @param currentPassword Contraseña actual
     * @param newPassword Nueva contraseña
     * @throws IllegalArgumentException si el atleta no existe o la contraseña actual es incorrecta
     */
    public void changePassword(UUID atletaUuid, String currentPassword, String newPassword) {
        logger.info("Cambiando contraseña para atleta: {}", atletaUuid);

        Athlete athlete = athleteRepository.findByIdForUpdate(atletaUuid)
                .filter(current -> current.getDeletedAt() == null)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró atleta con UUID: " + atletaUuid));

        // Verificar contraseña actual
        if (!passwordEncoder.matches(currentPassword, athlete.getPasswordHash())) {
            throw new IllegalArgumentException("La contraseña actual es incorrecta");
        }

        // Requisito 1.3: Hashear nueva contraseña de forma segura
        String hashedNewPassword = passwordEncoder.encode(newPassword);
        athlete.setPasswordHash(hashedNewPassword);

        athleteRepository.save(athlete);

        logger.info("Contraseña cambiada exitosamente para atleta: {}", atletaUuid);
    }

    /**
     * Retira el acceso y anonimiza los datos identificables sin destruir el historial
     * deportivo compartido en partidos, equipos y clasificaciones.
     */
    public void deleteAccount(UUID atletaUuid, String currentPassword, String confirmation) {
        if (!"ELIMINAR".equals(confirmation)) {
            throw new IllegalArgumentException("La confirmación de eliminación no es válida");
        }

        Athlete athlete = athleteRepository.findByIdForUpdate(atletaUuid)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró atleta con UUID: " + atletaUuid));

        if (athlete.getDeletedAt() != null) {
            throw new IllegalArgumentException("La cuenta ya fue eliminada");
        }

        if ("LOCAL".equals(athlete.getAuthProvider())
                && (currentPassword == null || !passwordEncoder.matches(currentPassword, athlete.getPasswordHash()))) {
            throw new IllegalArgumentException("La contraseña actual es incorrecta");
        }

        teamService.archiveTeamsForAccountDeletion(atletaUuid);
        refreshSessionRepository.revokeAllByAthleteUuid(atletaUuid, Instant.now());
        playerProfileRepository.findById(atletaUuid).ifPresent(profile -> {
            profile.setAlias("Jugador eliminado");
            playerProfileRepository.save(profile);
        });

        athlete.setEmail("deleted+" + atletaUuid + "@deleted.atleta.invalid");
        athlete.setNombre("Cuenta eliminada");
        athlete.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
        athlete.setAuthProvider("DELETED");
        athlete.setGoogleId(null);
        athlete.setPictureUrl(null);
        athlete.setDeletedAt(LocalDateTime.now());
        athleteRepository.save(athlete);
        logger.info("Cuenta anonimizada para atleta: {}", atletaUuid);
    }

    /**
     * Busca atletas por nombre (búsqueda parcial).
     * 
     * @param nombre Nombre o parte del nombre a buscar
     * @return Lista de atletas que coinciden
     */
    @Transactional(readOnly = true)
    public List<AthleteResponse> searchByName(String nombre) {
        logger.debug("Buscando atletas por nombre: {}", nombre);

        return athleteRepository.findByNombreContainingIgnoreCase(nombre)
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    /**
     * Obtiene todos los atletas registrados después de una fecha.
     * 
     * @param fecha Fecha de referencia
     * @return Lista de atletas registrados después de la fecha
     */
    @Transactional(readOnly = true)
    public List<AthleteResponse> findRegisteredAfter(LocalDateTime fecha) {
        logger.debug("Buscando atletas registrados después de: {}", fecha);

        return athleteRepository.findByCreatedAtAfter(fecha)
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    /**
     * Verifica si un email ya está registrado.
     * 
     * @param email Email a verificar
     * @return true si el email ya existe, false en caso contrario
     */
    @Transactional(readOnly = true)
    public boolean emailExists(String email) {
        return athleteRepository.existsByEmail(email);
    }

    /**
     * Obtiene el número total de atletas registrados.
     * 
     * @return Número total de atletas
     */
    @Transactional(readOnly = true)
    public long getTotalAthletes() {
        return athleteRepository.countAllAthletes();
    }

    /**
     * Convierte una entidad Athlete a AthleteResponse.
     * 
     * @param athlete Entidad a convertir
     * @return DTO de respuesta
     */
    private AthleteResponse convertToResponse(Athlete athlete) {
        AthleteResponse response = new AthleteResponse(
                athlete.getAtletaUuid(),
                athlete.getEmail(),
                athlete.getNombre(),
                athlete.getGenero(),
                athlete.getCreatedAt()
        );

        // Si tiene perfil de jugador, incluirlo en la respuesta
        if (athlete.getPlayerProfile() != null) {
            // Nota: La conversión del PlayerProfile se hará en PlayerProfileService
            // para evitar dependencias circulares
        }

        return response;
    }
}
