package com.acme.matchday;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.h2.tools.Server;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * An H2 database behind a TCP port, so that every query crosses a socket as it would with
 * PostgreSQL or MySQL, without anything to install.
 */
@Configuration
class DatabaseConfiguration {

    @Bean(initMethod = "start", destroyMethod = "stop")
    Server databaseServer() throws SQLException {
        String anyFreePort = "0";
        return Server.createTcpServer("-tcpPort", anyFreePort, "-ifNotExists");
    }

    @Bean
    DataSource dataSource(Server databaseServer) {
        String url = "jdbc:h2:tcp://localhost:" + databaseServer.getPort() + "/mem:matchday";
        return DataSourceBuilder.create().url(url).username("sa").password("").build();
    }
}
