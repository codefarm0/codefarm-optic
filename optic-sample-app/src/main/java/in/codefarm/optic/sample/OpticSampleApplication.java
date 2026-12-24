package in.codefarm.optic.sample;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OpticSampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(OpticSampleApplication.class, args);
    }
}
