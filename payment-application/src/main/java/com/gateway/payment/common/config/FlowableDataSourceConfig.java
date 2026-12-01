package com.gateway.payment.common.config;

import com.zaxxer.hikari.HikariDataSource;
import org.flowable.common.engine.impl.AbstractEngineConfiguration;
import org.flowable.common.spring.SpringEngineConfiguration;
import org.flowable.dmn.spring.SpringDmnEngineConfiguration;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.flowable.spring.boot.EngineConfigurationConfigurer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;

/**
 * Les paiements restent sur la source principale. Flowable (parcours, jobs, historique)
 * écrit dans {@code flowable.datasource}.
 */
@Configuration
public class FlowableDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(FlowableDataSourceConfig.class);

    @Bean(destroyMethod = "close")
    @Primary
    @ConfigurationProperties(prefix = "spring.datasource.hikari")
    public HikariDataSource dataSource(DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    @Bean
    @Primary
    public PlatformTransactionManager transactionManager(
            jakarta.persistence.EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean(name = "flowableDataSource", destroyMethod = "close")
    @ConfigurationProperties(prefix = "flowable.datasource.hikari")
    public HikariDataSource flowableDataSource(Environment environment) {
        DataSourceProperties properties = new DataSourceProperties();
        Binder.get(environment).bind("flowable.datasource", Bindable.ofInstance(properties));
        if (!StringUtils.hasText(properties.getUrl())) {
            throw new IllegalStateException("flowable.datasource.url est requis");
        }
        log.info("Flowable utilise {}", properties.getUrl());
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    @Bean(name = "flowableTransactionManager")
    public PlatformTransactionManager flowableTransactionManager(
            @Qualifier("flowableDataSource") DataSource flowableDataSource) {
        return new DataSourceTransactionManager(flowableDataSource);
    }

    @Bean
    public BeanPostProcessor flowableEngineDataSource(
            @Qualifier("flowableDataSource") DataSource flowableDataSource,
            @Qualifier("flowableTransactionManager") PlatformTransactionManager flowableTransactionManager) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof AbstractEngineConfiguration engine && bean instanceof SpringEngineConfiguration spring) {
                    engine.setDataSource(flowableDataSource);
                    spring.setTransactionManager(flowableTransactionManager);
                }
                return bean;
            }
        };
    }

    @Bean
    public EngineConfigurationConfigurer<SpringProcessEngineConfiguration> flowableProcessDataSource(
            @Qualifier("flowableDataSource") DataSource flowableDataSource,
            @Qualifier("flowableTransactionManager") PlatformTransactionManager flowableTransactionManager) {
        return engine -> bind(engine, flowableDataSource, flowableTransactionManager);
    }

    @Bean
    public EngineConfigurationConfigurer<SpringDmnEngineConfiguration> flowableDmnDataSource(
            @Qualifier("flowableDataSource") DataSource flowableDataSource,
            @Qualifier("flowableTransactionManager") PlatformTransactionManager flowableTransactionManager) {
        return engine -> bind(engine, flowableDataSource, flowableTransactionManager);
    }

    private static void bind(
            AbstractEngineConfiguration engine,
            DataSource dataSource,
            PlatformTransactionManager transactions) {
        engine.setDataSource(dataSource);
        if (engine instanceof SpringEngineConfiguration spring) {
            spring.setTransactionManager(transactions);
        }
    }
}
