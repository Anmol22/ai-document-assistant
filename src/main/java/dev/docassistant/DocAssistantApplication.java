package dev.docassistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the AI Document Assistant service. */
@SpringBootApplication
public class DocAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocAssistantApplication.class, args);
    }
}
