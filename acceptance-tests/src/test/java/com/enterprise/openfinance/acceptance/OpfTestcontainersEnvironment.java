package com.enterprise.openfinance.acceptance;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Singleton Testcontainers topology on a shared OPF network:
 * PostgreSQL 17, Apache Kafka KRaft 4.3, Redis 8.6, and WireMock 2.32 for LFI/TPP downstream stubs.
 */
public final class OpfTestcontainersEnvironment {

    public static final String TOPIC_CONSENT = "evt.of.consent.v1";
    public static final String TOPIC_MANDATE = "evt.pay.mandate.v1";
    public static final String TOPIC_VRP_PAYMENT = "evt.pay.payment.v1";
    public static final String TOPIC_SINGLE_PAYMENT_CMD = "openfinance.command.payment-execution.v1";
    public static final String TOPIC_PAYMENT_FAILED = "evt.pay.payment.failed.v1";

    private static final List<String> REQUIRED_TOPICS = List.of(
        TOPIC_CONSENT,
        TOPIC_MANDATE,
        TOPIC_VRP_PAYMENT,
        TOPIC_SINGLE_PAYMENT_CMD,
        TOPIC_PAYMENT_FAILED
    );

    private static final Network NETWORK = Network.newNetwork();

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
        DockerImageName.parse(
            "postgres@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d"
        ).asCompatibleSubstituteFor("postgres")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("opf-postgres")
        .withDatabaseName("opf_acceptance_db")
        .withUsername("opf_test")
        .withPassword("opf-accept-pass-" + "2026");

    private static final KafkaContainer KAFKA = new KafkaContainer(
        DockerImageName.parse(
            "apache/kafka@sha256:77e3df9054047a88b520d0cc46e16696d3b22022e1d580aeccd2632df6532837"
        )
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("opf-kafka");

    @SuppressWarnings("resource")
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
        DockerImageName.parse(
            "redis@sha256:d146f83b1e0f02fc27c26a50cee39338c736674c5959db84363e6ae3cd9e02d2"
        ).asCompatibleSubstituteFor("redis")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("opf-redis")
        .withExposedPorts(6379)
        .withStartupTimeout(Duration.ofSeconds(90));

    @SuppressWarnings("resource")
    private static final GenericContainer<?> WIREMOCK = new GenericContainer<>(
        DockerImageName.parse(
            "wiremock/wiremock@sha256:c616eeb5af8b0d8de2eaab3e02295dd05a7bec657fc1adbf481b8646cf5f19de"
        ).asCompatibleSubstituteFor("wiremock/wiremock")
    )
        .withNetwork(NETWORK)
        .withNetworkAliases("opf-wiremock")
        .withEnv("JAVA_OPTS", "-Xms64m -Xmx160m")
        .withExposedPorts(8080)
        .waitingFor(Wait.forHttp("/__admin/mappings").forStatusCode(200))
        .withStartupTimeout(Duration.ofSeconds(120));

    static {
        Startables.deepStart(POSTGRES, KAFKA, REDIS, WIREMOCK).join();
        ensureTopicsExist();
    }

    private OpfTestcontainersEnvironment() {}

    public static void ensureStarted() {
        if (!POSTGRES.isRunning()
            || !KAFKA.isRunning()
            || !REDIS.isRunning()
            || !WIREMOCK.isRunning()) {
            throw new IllegalStateException("OPF Testcontainers stack is not running");
        }
    }

    public static void registerProperties(DynamicPropertyRegistry registry) {
        ensureStarted();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource." + "password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("management.health.redis.enabled", () -> "true");

        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("openfinance.recurringpayments.storage-mode", () -> "postgres-redis");
    }

    public static String wireMockBaseUrl() {
        ensureStarted();
        return "http://" + WIREMOCK.getHost() + ":" + WIREMOCK.getMappedPort(8080);
    }

    public static KafkaConsumer<String, String> newConsumerAtTail(Collection<String> topics) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "opf-acc-consumer-" + UUID.randomUUID());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props);
        List<TopicPartition> partitions = new ArrayList<>();
        for (String topic : topics) {
            partitions.add(new TopicPartition(topic, 0));
        }
        consumer.assign(partitions);
        consumer.seekToEnd(partitions);
        for (TopicPartition partition : partitions) {
            consumer.position(partition);
        }
        return consumer;
    }

    private static void ensureTopicsExist() {
        try (AdminClient admin = AdminClient.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers())
        )) {
            var existing = admin.listTopics().names().get(15, TimeUnit.SECONDS);
            List<NewTopic> toCreate = new ArrayList<>();
            for (String topic : REQUIRED_TOPICS) {
                if (!existing.contains(topic)) {
                    toCreate.add(new NewTopic(topic, 1, (short) 1));
                }
            }
            if (!toCreate.isEmpty()) {
                admin.createTopics(toCreate).all().get(15, TimeUnit.SECONDS);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize OPF Kafka topics", ex);
        }
    }
}
