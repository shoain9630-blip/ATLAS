package com.example

import com.example.core.tools.ConnectorHubService
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorHubServiceTest {

    private val hub = ConnectorHubService()

    @Test
    fun endpointValidationAllowsHttpsAndLoopbackOnly() {
        assertTrue(hub.validateEndpointUrl("https://mcp.example.com/rpc").isSuccess)
        assertTrue(hub.validateEndpointUrl("http://localhost:8080/mcp").isSuccess)
        assertTrue(hub.validateEndpointUrl("http://127.0.0.1:9000/mcp").isSuccess)
        assertTrue(hub.validateEndpointUrl("http://10.0.2.2:11434/mcp").isSuccess)
        assertTrue(hub.validateEndpointUrl("http://insecure.example.com/mcp").isFailure)
        assertTrue(hub.validateEndpointUrl("   ").isFailure)
    }

    @Test
    fun discoveryMatchesEnglishAndHinglishQueries() {
        assertTrue(hub.discoverConnectorsForQuery("cron lagao").any { it.id == "workmanager_cron" })
        assertTrue(hub.discoverConnectorsForQuery("github dikhao").any { it.id == "github" })
        assertTrue(hub.discoverConnectorsForQuery("mcp server").any { it.id == "mcp_rpc" })
        assertTrue(hub.discoverConnectorsForQuery("composio connect").any { it.id == "composio" })
    }
}
