package com.scholarmba.ai.operations;

import org.flywaydb.core.Flyway;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.flyway.FlywayProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;

/** Non-HTTP deployment command, using exactly the packaged Flyway migrations. */
@Component
@ConditionalOnProperty(name = "edupilot.tools.migration-command")
public class MigrationCommand implements ApplicationRunner {
    private final DataSource dataSource;
    private final Environment environment;
    private final ConfigurableApplicationContext context;
    public MigrationCommand(DataSource dataSource, Environment environment, ConfigurableApplicationContext context) {
        this.dataSource = dataSource; this.environment = environment; this.context = context;
    }
    @Override public void run(ApplicationArguments arguments) {
        String command = environment.getRequiredProperty("edupilot.tools.migration-command");
        if (!java.util.Set.of("validate", "migrate").contains(command)
                || environment.getProperty("spring.flyway.enabled", Boolean.class, true)
                || !"none".equals(environment.getProperty("spring.main.web-application-type")))
            throw new IllegalStateException("MIGRATION_COMMAND_REQUIRES_OFFLINE_MODE_AND_EXPLICIT_FLYWAY_DISABLED");
        var properties = Binder.get(environment).bind("spring.flyway", FlywayProperties.class).orElseGet(FlywayProperties::new);
        Flyway flyway = Flyway.configure().dataSource(dataSource)
                .locations(properties.getLocations().toArray(String[]::new))
                .schemas(properties.getSchemas().toArray(String[]::new))
                .defaultSchema(properties.getDefaultSchema()).table(properties.getTable())
                .ignoreMigrationPatterns("*:pending")
                .baselineOnMigrate(false).cleanDisabled(true).validateOnMigrate(true).load();
        execute(flyway, command);
        context.close();
    }
    static void execute(Flyway flyway, String command) {
        flyway.validate();
        if ("migrate".equals(command)) { flyway.migrate(); flyway.validate(); }
    }
}
