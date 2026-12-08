package com.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import com.ledger.support.IntegrationTestConfig;

@SpringBootTest
@Import(IntegrationTestConfig.class)
class LedgerApplicationTests {

	@Test
	void contextLoads() {
	}

}
