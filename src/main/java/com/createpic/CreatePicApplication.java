package com.createpic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication(scanBasePackages = {"com.createpic", "com.jihuapic", "com.zzz", "com.kuaidi", "com.shangcheng", "com.database", "com.lcms", "com.rebate", "com.xgcp"})
public class CreatePicApplication {

    public static void main(String[] args) {
        SpringApplication.run(CreatePicApplication.class, args);
    }
}
    