package com.createpic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.createpic", "com.jihuapic", "com.zzz"})
public class CreatePicApplication {

    public static void main(String[] args) {
        SpringApplication.run(CreatePicApplication.class, args);
    }
}
