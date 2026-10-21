package com.scholarmba.robotrunner;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(RobotRunnerProperties.class)
public class RobotRunnerApplication {

    public static void main(String[] args) {
        SpringApplication.run(RobotRunnerApplication.class, args);
    }
}
