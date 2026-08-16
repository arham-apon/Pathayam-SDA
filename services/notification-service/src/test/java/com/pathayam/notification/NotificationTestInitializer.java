package com.pathayam.notification;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

public class NotificationTestInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16"))
            .withDatabaseName("pathayam_notification")
            .withUsername("notification_user")
            .withPassword("notification_pass");

    static final RabbitMQContainer RABBIT = new RabbitMQContainer(
            DockerImageName.parse("rabbitmq:3.12-management"))
            .withExposedPorts(5672);

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        POSTGRES.start();
        RABBIT.start();
        TestPropertyValues.of(
                "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "spring.datasource.username=" + POSTGRES.getUsername(),
                "spring.datasource.password=" + POSTGRES.getPassword(),
                "spring.rabbitmq.host=" + RABBIT.getHost(),
                "spring.rabbitmq.port=" + RABBIT.getMappedPort(5672),
                "spring.rabbitmq.username=" + RABBIT.getAdminUsername(),
                "spring.rabbitmq.password=" + RABBIT.getAdminPassword()
        ).applyTo(context.getEnvironment());
    }
}
