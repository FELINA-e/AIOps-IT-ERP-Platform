package com.aiops.backend;

import com.aiops.backend.service.AnomalyDetectionService;
import com.aiops.backend.service.MonitoringScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// Vérifie que les tests tournent sur une configuration isolée
@SpringBootTest
@ActiveProfiles("test")
class TestEnvironmentSafetyTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Test
    void contextLoadsOnIsolatedInMemoryDatabase() {
        assertThat(datasourceUrl).startsWith("jdbc:h2:mem:");
        assertThat(datasourceUrl).doesNotContain("5434");
    }

    @Test
    void monitoringSchedulerIsDisabledDuringTests() {
        assertThat(applicationContext.getBeanNamesForType(MonitoringScheduler.class))
                .isEmpty();
    }

    @Test
    void monitoringSchedulerPropertyControlsBeanActivation() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(AnomalyDetectionService.class, () -> mock(AnomalyDetectionService.class))
                .withUserConfiguration(MonitoringScheduler.class);

        runner.run(ctx -> assertThat(ctx).hasSingleBean(MonitoringScheduler.class));
        runner.withPropertyValues("aiops.monitoring.enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(MonitoringScheduler.class));
        runner.withPropertyValues("aiops.monitoring.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(MonitoringScheduler.class));
    }
}
