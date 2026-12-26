package com.atleta.demo.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.io.FileSystemResource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DeployConfigurationContractTest {
    @Test
    void placeholderDeployJobsMustNotAccessSecretsOrMutateDatabases() {
        YamlMapFactoryBean workflow = new YamlMapFactoryBean();
        workflow.setResources(new FileSystemResource(".github/workflows/ci.yml"));
        Map<?, ?> jobs = (Map<?, ?>) workflow.getObject().get("jobs");
        for (String name : List.of("deploy-staging", "deploy-production")) {
            Map<?, ?> job = (Map<?, ?>) jobs.get(name);
            assertThat(job.get("environment")).isNull();
            List<?> steps = (List<?>) job.get("steps");
            assertThat(steps).hasSize(1);
            Map<?, ?> refusal = (Map<?, ?>) steps.getFirst();
            assertThat(refusal.get("env")).isNull();
            assertThat(refusal.get("uses")).isNull();
            assertThat((String) refusal.get("run"))
                    .contains("exit 1")
                    .doesNotContain("flyway:", "backup-database.sh", "${{ secrets.");
        }
    }
}
