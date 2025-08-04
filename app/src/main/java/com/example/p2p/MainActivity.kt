package com.example.p2papp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    P2PScreen()
                }

        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun P2PScreen(viewModel: P2PViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Header
        Text(
            text = "P2P Chat",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        // Connection Section
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "Connection",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                // My IP display
                Text(
                    text = "My IP: ${uiState.myIp}:${uiState.myPort}",
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row {
                    Button(onClick = { viewModel.startServerOnAvailablePort() }) {
                        Text("Start Server (Auto Port)")
                    }
                    Button(onClick = { viewModel.connectToAvailablePorts() }) {
                        Text("Smart Connect")
                    }
                }
                Button(onClick = { viewModel.tryMultiplePorts() }) {
                    Text("Test Ports")
                }
                Button(onClick = { viewModel.diagnoseMultiplePorts() }) {
                    Text("Scan Ports")
                }
                Button(onClick = { viewModel.tryWebSocketStyleConnection() }) {
                    Text("Try WebSocket")
                }
                Button(onClick = { viewModel.tryAlternativeConnection() }) {
                    Text("Try Alternative")
                }
                Button(onClick = { viewModel.diagnoseConnection() }) {
                    Text("Diagnose")
                }
                // Peer IP input
                OutlinedTextField(
                    value = uiState.peerIpInput,
                    onValueChange = { viewModel.updatePeerIpInput(it) },
                    label = { Text("Peer IP:Port") },
                    placeholder = { Text("192.168.1.100:8080") },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Button(
                        onClick = { viewModel.startServer() },
                        enabled = !uiState.isServerRunning
                    ) {
                        Text(if (uiState.isServerRunning) "Server Running" else "Start Server")
                    }

                    Button(
                        onClick = { viewModel.connectToPeer() },
                        enabled = uiState.peerIpInput.isNotBlank() && !uiState.isConnected
                    ) {
                        Text(if (uiState.isConnected) "Connected" else "Connect")
                    }
                }

                // Status
                Text(
                    text = uiState.connectionStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        uiState.connectionStatus.contains("Connected") -> MaterialTheme.colorScheme.primary
                        uiState.connectionStatus.contains("Error") -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }

        // Messages Section
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "Messages",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(uiState.messages) { message ->
                        MessageItem(message = message)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Message input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = uiState.messageInput,
                        onValueChange = { viewModel.updateMessageInput(it) },
                        label = { Text("Message") },
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        onClick = { viewModel.sendMessage() },
                        enabled = uiState.messageInput.isNotBlank() && uiState.isConnected
                    ) {
                        Text("Send")
                    }
                }
            }
        }
    }
}

@Composable
fun MessageItem(message: Message) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (message.isSent) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "${if (message.isSent) "Sent" else "Received"} at ${message.timestamp}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}