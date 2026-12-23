package dev.biribiri.elysium;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration;

/**
 * Starts the server, or runs a command instead when the arguments name one. See {@link CommandRunner}.
 */
// Access tokens are opaque, so the signing key this would generate at startup is never used.
@SpringBootApplication(exclude = OAuth2AuthorizationServerJwtAutoConfiguration.class)
@ConfigurationPropertiesScan
public class ElysiumApplication {

    public static void main(String[] args) throws Exception {
        if (CommandRunner.isCommand(args)) {
            System.exit(CommandRunner.run(args));
        }
        var application = new SpringApplication(ElysiumApplication.class);
        application.addListeners(new SystemdReadiness());
        application.run(args);
    }

}
