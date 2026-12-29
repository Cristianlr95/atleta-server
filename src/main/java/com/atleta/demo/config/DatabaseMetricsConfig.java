package com.atleta.demo.config;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.function.Supplier;

/**
 * Configuración de métricas personalizadas para la base de datos Atleta.
 * Registra métricas de HikariCP y métricas específicas del dominio.
 */
@Configuration
public class DatabaseMetricsConfig {

    private final JdbcTemplate jdbcTemplate;
    private final MeterRegistry meterRegistry;

    public DatabaseMetricsConfig(@Lazy JdbcTemplate jdbcTemplate, @Lazy MeterRegistry meterRegistry) {
        this.jdbcTemplate = jdbcTemplate;
        this.meterRegistry = meterRegistry;
    }

    /**
     * Configura métricas de HikariCP cuando Prometheus está habilitado.
     */
    @Bean
    @ConditionalOnProperty(name = "management.prometheus.metrics.export.enabled", havingValue = "true")
    public MeterBinder hikariMetrics(DataSource dataSource) {
        if (dataSource instanceof HikariDataSource hikariDataSource) {
            return registry -> {
                // Registrar métricas básicas de HikariCP manualmente
                Gauge.builder("hikari.connections.active", hikariDataSource, 
                    ds -> (double) ds.getHikariPoolMXBean().getActiveConnections())
                    .description("Active connections")
                    .register(registry);
                
                Gauge.builder("hikari.connections.idle", hikariDataSource,
                    ds -> (double) ds.getHikariPoolMXBean().getIdleConnections())
                    .description("Idle connections")
                    .register(registry);
                
                Gauge.builder("hikari.connections.total", hikariDataSource,
                    ds -> (double) ds.getHikariPoolMXBean().getTotalConnections())
                    .description("Total connections")
                    .register(registry);
                
                Gauge.builder("hikari.connections.max", hikariDataSource,
                    ds -> (double) ds.getMaximumPoolSize())
                    .description("Max connections")
                    .register(registry);
            };
        }
        return registry -> {};
    }

    /**
     * Registra métricas personalizadas del dominio Atleta cuando la aplicación está lista.
     */
    @EventListener
    public void handleApplicationReady(ApplicationReadyEvent event) {
        registerCustomDatabaseMetrics();
    }

    /**
     * Registra métricas específicas del dominio Atleta.
     */
    private void registerCustomDatabaseMetrics() {
        registerCountMetric("atleta.athletes.active", "Número de atletas activos en el sistema",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM player_profiles WHERE trust_score > 0", Integer.class));

        registerCountMetric("atleta.matches.created", "Número de partidos en estado CREADO",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM matches WHERE estado = ?", Integer.class, "CREADO"));
        registerCountMetric("atleta.matches.started", "Número de partidos en estado INICIADO",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM matches WHERE estado = ?", Integer.class, "INICIADO"));
        registerCountMetric("atleta.matches.finished", "Número de partidos en estado FINALIZADO",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM matches WHERE estado = ?", Integer.class, "FINALIZADO"));

        registerCountMetric("atleta.teams.total", "Número total de equipos registrados",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(*) FROM teams", Integer.class));
        registerCountMetric("atleta.players.with_positions", "Número de jugadores con al menos una posición asignada",
                () -> jdbcTemplate.queryForObject("SELECT COUNT(DISTINCT player_id) FROM player_positions", Integer.class));
    }

    private void registerCountMetric(String name, String description, Supplier<Integer> query) {
        Gauge.builder(name, this, config -> config.count(query))
                .description(description)
                .register(meterRegistry);
    }

    /** The existing metric contract returns zero for absent or unavailable counts. */
    private Double count(Supplier<Integer> query) {
        try {
            Integer count = query.get();
            return count != null ? count.doubleValue() : 0.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * Customizer para configurar el registro de métricas.
     */
    @Bean
    public MeterRegistryCustomizer<MeterRegistry> metricsCommonTags() {
        return registry -> registry.config().commonTags("application", "atleta-server");
    }
}
