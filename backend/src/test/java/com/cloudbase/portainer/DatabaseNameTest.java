package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DatabaseNameTest {

    @Test
    void aNewDatabaseNeverGetsTheNameOfAServersOwn() {
        assertEquals("mysql_db", ComposeGenerator.newDatabaseName("MySQL"));
        assertEquals("admin_db", ComposeGenerator.newDatabaseName("admin"));
        assertEquals("shop_db", ComposeGenerator.newDatabaseName("shop-db"));
    }

    @Test
    void existingOnesKeepTheirName() {
        assertEquals("mysql", ComposeGenerator.sanitizeDbIdentifier("mysql"));
    }
}
