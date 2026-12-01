package com.m2i.omnicanal.presentation.config;

import com.m2i.omnicanal.presentation.aop.logging.LoggingAspect;

import io.github.jhipster.config.JHipsterConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

@Configuration
@EnableAspectJAutoProxy
public class LoggingAspectConfiguration {

    @Bean
    @Profile(JHipsterConstants.SPRING_PROFILE_DEVELOPMENT)
    @Conditional(DebugActif.class)
    public LoggingAspect loggingAspect(Environment env) {
        return new LoggingAspect(env);
    }

    /** L'aspect n'est chargé que si son logger est en debug, sinon chaque appel le traverse pour rien. */
    static class DebugActif implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String niveau = context.getEnvironment().getProperty(
                    "logging.level.com.m2i.omnicanal.presentation", "INFO");
            return "DEBUG".equalsIgnoreCase(niveau) || "TRACE".equalsIgnoreCase(niveau);
        }
    }
}
