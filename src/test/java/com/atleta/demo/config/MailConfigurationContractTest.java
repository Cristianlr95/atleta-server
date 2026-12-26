package com.atleta.demo.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MailConfigurationContractTest {
    @Test
    void configuresExplicitTimeoutsAndProviderTlsOptionsWithoutRequiringSmtpLocally() {
        YamlMapFactoryBean yaml = new YamlMapFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Map<?, ?> spring = (Map<?, ?>) yaml.getObject().get("spring");
        Map<?, ?> mail = (Map<?, ?>) spring.get("mail");
        Map<?, ?> properties = (Map<?, ?>) mail.get("properties");
        assertThat(properties).isNotNull();
        assertThat(properties.get("[mail.smtp.connectiontimeout]"))
                .isEqualTo("${MAIL_SMTP_CONNECTION_TIMEOUT_MS:5000}");
        assertThat(properties.get("[mail.smtp.timeout]"))
                .isEqualTo("${MAIL_SMTP_READ_TIMEOUT_MS:10000}");
        assertThat(properties.get("[mail.smtp.writetimeout]"))
                .isEqualTo("${MAIL_SMTP_WRITE_TIMEOUT_MS:10000}");
        assertThat(properties.get("[mail.smtp.auth]"))
                .isEqualTo("${MAIL_SMTP_AUTH:false}");
        assertThat(properties.get("[mail.smtp.starttls.enable]"))
                .isEqualTo("${MAIL_SMTP_STARTTLS:false}");
        assertThat(properties.get("[mail.smtp.starttls.required]"))
                .isEqualTo("${MAIL_SMTP_STARTTLS_REQUIRED:false}");
        assertThat(properties.get("[mail.smtp.ssl.checkserveridentity]"))
                .isEqualTo("${MAIL_SMTP_CHECK_SERVER_IDENTITY:true}");
    }
}
