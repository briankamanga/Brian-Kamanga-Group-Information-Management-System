package com.briankamangagroup.briankamangagroup_information_management_system;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:context-loads;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
		"spring.datasource.username=sa",
		"spring.datasource.password=",
		"spring.datasource.driver-class-name=org.h2.Driver",
		"spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
		"spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"spring.jpa.show-sql=false",
		"app.security.bootstrap-admin-username=context-test-admin",
		"app.security.bootstrap-admin-password=context-test-password-123"
})
class BriankamangagroupInformationManagementSystemBackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
