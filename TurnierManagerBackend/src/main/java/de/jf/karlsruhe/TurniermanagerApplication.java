package de.jf.karlsruhe;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.boot.autoconfigure.domain.EntityScan;

@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
@EntityScan(basePackages = "de.jf.karlsruhe.model.base")
public class TurniermanagerApplication {

	public static void main(String[] args) {
		SpringApplication.run(TurniermanagerApplication.class, args);
	}

}
