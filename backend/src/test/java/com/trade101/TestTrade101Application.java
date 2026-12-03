package com.trade101;

import org.springframework.boot.SpringApplication;

public class TestTrade101Application {

	public static void main(String[] args) {
		SpringApplication.from(Trade101Application::main).with(TestcontainersConfiguration.class).run(args);
	}

}
