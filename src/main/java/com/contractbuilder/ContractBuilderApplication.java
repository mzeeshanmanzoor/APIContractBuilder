package com.contractbuilder;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication(exclude = MongoAutoConfiguration.class)
public class ContractBuilderApplication {
    public static void main(String[] args) {
        SpringApplication app=new SpringApplication(ContractBuilderApplication.class);
        String os=System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT);
        boolean desktop=os.contains("win")||os.contains("mac")||System.getenv("DISPLAY")!=null||System.getenv("WAYLAND_DISPLAY")!=null;
        // Keep headless CI/Linux environments usable while allowing a chooser on a desktop JDK.
        app.setHeadless(!desktop);
        app.run(args);
    }
}
