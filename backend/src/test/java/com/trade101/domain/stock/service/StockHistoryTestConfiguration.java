package com.trade101.domain.stock.service;

import com.trade101.domain.stock.repository.StockChartHistoryRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
@Import({StockChartHistoryRepository.class, StockChartHistoryService.class})
public class StockHistoryTestConfiguration {
    @Bean(initMethod = "start", destroyMethod = "stop")
    MySQLContainer historyMysql() {
        return new MySQLContainer(DockerImageName.parse("mysql:8.4"));
    }

    @Bean(destroyMethod = "close")
    HikariDataSource historyDataSource(MySQLContainer mysql) {
        var pool = new HikariConfig();
        pool.setJdbcUrl(mysql.getJdbcUrl());
        pool.setUsername(mysql.getUsername());
        pool.setPassword(mysql.getPassword());
        return new HikariDataSource(pool);
    }

    @Bean
    JdbcTemplate historyJdbc(HikariDataSource dataSource) {
        Flyway.configure().dataSource(dataSource).load().migrate();
        return new JdbcTemplate(dataSource);
    }
}
