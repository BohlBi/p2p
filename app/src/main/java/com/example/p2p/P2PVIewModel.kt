package com.example.p2papp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.*
import java.net.*
import java.text.SimpleDateFormat
import java.util.*

data class Message(
    val content: String,
    val timestamp: String,
    val isSent: Boolean
)

data class P2PUiState(
    val myIp: String = "",
    val myPort: Int = 8080,
    val peerIpInput: String = "",
    val isServerRunning: Boolean = false,
    val isConnected: Boolean = false,
    val connectionStatus: String = "Disconnected",
    val messages: List<Message> = emptyList(),
    val messageInput: String = ""
)

class P2PViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(P2PUiState())
    val uiState: StateFlow<P2PUiState> = _uiState.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var outputStream: PrintWriter? = null
    private var inputStream: BufferedReader? = null

    private val dateFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    init {
        getMyIpAddress()
    }

    private fun getMyIpAddress() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var localMobileIp: String? = null
                var localWifiIp: String? = null

                // First, get local IPs for reference
                val interfaces = NetworkInterface.getNetworkInterfaces()
                for (netInterface in Collections.list(interfaces)) {
                    val interfaceName = netInterface.name.lowercase()
                    val addresses = netInterface.inetAddresses

                    for (addr in Collections.list(addresses)) {
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("127.") || ip == "0.0.0.0") continue

                            // Mobile data interfaces
                            if (interfaceName.contains("rmnet") ||
                                interfaceName.contains("ccmni") ||
                                interfaceName.contains("pdp") ||
                                interfaceName.contains("ppp") ||
                                interfaceName.contains("cellular") ||
                                interfaceName.contains("mobile")) {
                                localMobileIp = ip
                            }
                            // WiFi interfaces
                            else if (interfaceName.contains("wlan") ||
                                interfaceName.contains("wifi") ||
                                (ip.startsWith("192.168.") || ip.startsWith("10.") ||
                                        ip.startsWith("172."))) {
                                if (localWifiIp == null) localWifiIp = ip
                            }
                        }
                    }
                }

                // Now try to get the public IP address
                val publicIp = getPublicIpAddress()

                if (publicIp != null) {
                    withContext(Dispatchers.Main) {
                        val connectionType = if (localMobileIp != null) "Mobile Data" else "WiFi"
                        val localIp = localMobileIp ?: localWifiIp ?: "Unknown"

                        _uiState.value = _uiState.value.copy(
                            myIp = publicIp,
                            connectionStatus = "Public IP: $publicIp ($connectionType)\nLocal IP: $localIp"
                        )
                    }
                } else {
                    // Fallback to local IP if public IP detection fails
                    val selectedIp = localMobileIp ?: localWifiIp
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            myIp = selectedIp ?: "Unable to get IP",
                            connectionStatus = "Using local IP: $selectedIp (Public IP detection failed)"
                        )
                    }
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        myIp = "Unable to get IP",
                        connectionStatus = "IP detection failed: ${e.message}"
                    )
                }
            }
        }
    }

    private suspend fun getPublicIpAddress(): String? {
        val publicIpServices = listOf(
            "https://api.ipify.org",
            "https://icanhazip.com",
            "https://ipecho.net/plain",
            "https://myexternalip.com/raw"
        )

        for (service in publicIpServices) {
            try {
                val url = URL(service)
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 5000
                connection.readTimeout = 5000

                val responseCode = connection.responseCode
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    val reader = BufferedReader(InputStreamReader(connection.inputStream))
                    val publicIp = reader.readLine().trim()
                    reader.close()
                    connection.disconnect()

                    // Validate IP format
                    if (isValidIpAddress(publicIp)) {
                        return publicIp
                    }
                }
                connection.disconnect()
            } catch (e: Exception) {
                // Try next service
                continue
            }
        }
        return null
    }

    private fun isValidIpAddress(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false

        return parts.all { part ->
            try {
                val num = part.toInt()
                num in 0..255
            } catch (e: NumberFormatException) {
                false
            }
        }
    }

    fun updatePeerIpInput(input: String) {
        _uiState.value = _uiState.value.copy(peerIpInput = input)
    }

    fun updateMessageInput(input: String) {
        _uiState.value = _uiState.value.copy(messageInput = input)
    }

    fun startServer() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                serverSocket = ServerSocket(_uiState.value.myPort)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isServerRunning = true,
                        connectionStatus = "Server started, waiting for connection..."
                    )
                }

                // Warte auf eingehende Verbindung
                val socket = serverSocket?.accept()
                socket?.let {
                    setupConnection(it)
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            isConnected = true,
                            connectionStatus = "✅ Connected to ${socket.remoteSocketAddress}"
                        )
                    }
                    startListening()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Error starting server: ${e.message}"
                    )
                }
            }
        }
    }

    // Main connection function with retry logic
    fun connectToPeer() {
        viewModelScope.launch(Dispatchers.IO) {
            val maxRetries = 3
            var retryCount = 0
            var delay = 1000L // Start with 1 second

            while (retryCount < maxRetries) {
                try {
                    val peerInfo = _uiState.value.peerIpInput.split(":")
                    if (peerInfo.size != 2) {
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                connectionStatus = "❌ Invalid format. Use IP:PORT"
                            )
                        }
                        return@launch
                    }

                    val peerIp = peerInfo[0]
                    val peerPort = peerInfo[1].toIntOrNull() ?: return@launch

                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            connectionStatus = "🔄 Attempt ${retryCount + 1}/$maxRetries: Connecting to $peerIp:$peerPort..."
                        )
                    }

                    val socket = Socket()
                    // Increase timeout for mobile connections
                    socket.connect(InetSocketAddress(peerIp, peerPort), 10000)

                    setupConnection(socket)
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            isConnected = true,
                            connectionStatus = "✅ Connected to $peerIp:$peerPort"
                        )
                    }
                    startListening()
                    return@launch // Success!

                } catch (e: Exception) {
                    retryCount++
                    if (retryCount < maxRetries) {
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                connectionStatus = "⚠️ Attempt $retryCount failed. Retrying in ${delay/1000}s... (${e.message})"
                            )
                        }
                        kotlinx.coroutines.delay(delay)
                        delay *= 2 // Exponential backoff
                    } else {
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                connectionStatus = "❌ Connection failed after $maxRetries attempts: ${e.message}"
                            )
                        }
                    }
                }
            }
        }
    }

    // Alternative connection methods
    fun tryAlternativeConnection() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerInfo = _uiState.value.peerIpInput.split(":")
                if (peerInfo.size != 2) return@launch

                val peerIp = peerInfo[0]
                val peerPort = peerInfo[1].toIntOrNull() ?: return@launch

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔄 Trying alternative connection methods..."
                    )
                }

                // Method 1: Try different local ports
                for (localPort in 8080..8090) {
                    try {
                        val socket = Socket()
                        socket.reuseAddress = true
                        socket.bind(InetSocketAddress(localPort))
                        socket.connect(InetSocketAddress(peerIp, peerPort), 5000)

                        setupConnection(socket)
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isConnected = true,
                                connectionStatus = "✅ Connected via local port $localPort"
                            )
                        }
                        startListening()
                        return@launch
                    } catch (e: Exception) {
                        continue // Try next port
                    }
                }

                // Method 2: Reverse connection attempt
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔄 Attempting reverse connection..."
                    )
                }

                startServer() // Try to be the server instead

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ All connection methods failed: ${e.message}"
                    )
                }
            }
        }
    }

    // Connection diagnostics
    fun diagnoseConnection() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerInfo = _uiState.value.peerIpInput.split(":")
                if (peerInfo.size != 2) return@launch

                val peerIp = peerInfo[0]
                val peerPort = peerInfo[1].toIntOrNull() ?: return@launch

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔍 Running connection diagnostics..."
                    )
                }

                val diagnostics = mutableListOf<String>()

                // Test 1: Check if IP is reachable
                try {
                    val reachable = InetAddress.getByName(peerIp).isReachable(3000)
                    diagnostics.add("IP Reachable: ${if (reachable) "✅ Yes" else "❌ No"}")
                } catch (e: Exception) {
                    diagnostics.add("IP Reachable: ❌ Error - ${e.message}")
                }

                // Test 2: Check our network type
                diagnostics.add("Our IP: ${_uiState.value.myIp}")
                val networkType = when {
                    _uiState.value.myIp.startsWith("10.") ||
                            _uiState.value.myIp.startsWith("172.") ||
                            _uiState.value.myIp.startsWith("192.168.") -> "🔒 Private (behind NAT)"
                    else -> "🌐 Public"
                }
                diagnostics.add("Network Type: $networkType")

                // Test 3: Port scan
                try {
                    val socket = Socket()
                    socket.connect(InetSocketAddress(peerIp, peerPort), 3000)
                    socket.close()
                    diagnostics.add("Port $peerPort: ✅ Open")
                } catch (e: Exception) {
                    diagnostics.add("Port $peerPort: ❌ Closed/Filtered")
                }

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "📊 Diagnostics:\n" + diagnostics.joinToString("\n")
                    )
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Diagnostics failed: ${e.message}"
                    )
                }
            }
        }
    }

    private fun setupConnection(socket: Socket) {
        clientSocket = socket
        outputStream = PrintWriter(socket.getOutputStream(), true)
        inputStream = BufferedReader(InputStreamReader(socket.getInputStream()))
    }

    private fun startListening() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                while (clientSocket?.isConnected == true) {
                    val message = inputStream?.readLine()
                    if (message != null) {
                        withContext(Dispatchers.Main) {
                            addMessage(message, false)
                        }
                    } else {
                        break
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isConnected = false,
                        connectionStatus = "❌ Connection lost: ${e.message}"
                    )
                }
            }
        }
    }
    // Try multiple common ports that might not be blocked
    fun tryMultiplePorts() {
        viewModelScope.launch(Dispatchers.IO) {
            val commonPorts = listOf(
                80,    // HTTP - often allowed
                443,   // HTTPS - often allowed
                53,    // DNS - sometimes allowed
                22,    // SSH - sometimes allowed
                25,    // SMTP - sometimes allowed
                993,   // IMAPS - sometimes allowed
                995,   // POP3S - sometimes allowed
                8443,  // Alternative HTTPS
                9090,  // Alternative port
                3000,  // Development port
                5000   // Alternative port
            )

            withContext(Dispatchers.Main) {
                _uiState.value = _uiState.value.copy(
                    connectionStatus = "🔍 Testing multiple ports for availability..."
                )
            }

            val availablePorts = mutableListOf<Int>()

            for (port in commonPorts) {
                try {
                    val serverSocket = ServerSocket(port)
                    serverSocket.close()
                    availablePorts.add(port)
                } catch (e: Exception) {
                    // Port not available
                }
            }

            withContext(Dispatchers.Main) {
                if (availablePorts.isNotEmpty()) {
                    val portList = availablePorts.joinToString(", ")
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "✅ Available ports: $portList\nTry using one of these ports!",
                        myPort = availablePorts.first() // Use first available port
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ No common ports available. Mobile carrier may be blocking all incoming connections."
                    )
                }
            }
        }
    }

    // Enhanced diagnostics with multiple ports
    fun diagnoseMultiplePorts() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerInfo = _uiState.value.peerIpInput.split(":")
                if (peerInfo.size != 2) return@launch

                val peerIp = peerInfo[0]
                val testPorts = listOf(80, 443, 8080, 8443, 22, 53, 993, 25)

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔍 Testing multiple ports on $peerIp..."
                    )
                }

                val diagnostics = mutableListOf<String>()
                val openPorts = mutableListOf<Int>()

                // Test multiple ports
                for (port in testPorts) {
                    try {
                        val socket = Socket()
                        socket.connect(InetSocketAddress(peerIp, port), 2000)
                        socket.close()
                        diagnostics.add("Port $port: ✅ Open")
                        openPorts.add(port)
                    } catch (e: Exception) {
                        diagnostics.add("Port $port: ❌ Closed")
                    }
                }

                // Network info
                diagnostics.add("Our IP: ${_uiState.value.myIp}")
                diagnostics.add("Target IP: $peerIp")

                // Suggestions
                if (openPorts.isNotEmpty()) {
                    diagnostics.add("💡 Suggestion: Try ports ${openPorts.joinToString(", ")}")
                } else {
                    diagnostics.add("💡 Suggestion: Consider using a relay server or different connection method")
                }

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "📊 Port Scan Results:\n" + diagnostics.joinToString("\n")
                    )
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Port diagnostics failed: ${e.message}"
                    )
                }
            }
        }
    }

    // WebSocket-style connection (often less blocked)
    fun tryWebSocketStyleConnection() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerInfo = _uiState.value.peerIpInput.split(":")
                if (peerInfo.size != 2) return@launch

                val peerIp = peerInfo[0]
                val peerPort = peerInfo[1].toIntOrNull() ?: return@launch

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔄 Trying WebSocket-style connection..."
                    )
                }

                val socket = Socket()
                socket.connect(InetSocketAddress(peerIp, peerPort), 10000)

                // Send HTTP-like handshake (might bypass some filters)
                val output = PrintWriter(socket.getOutputStream(), true)
                output.println("GET /p2p HTTP/1.1")
                output.println("Host: $peerIp:$peerPort")
                output.println("Upgrade: websocket")
                output.println("Connection: Upgrade")
                output.println("")

                setupConnection(socket)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isConnected = true,
                        connectionStatus = "✅ WebSocket-style connection established!"
                    )
                }
                startListening()

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ WebSocket-style connection failed: ${e.message}"
                    )
                }
            }
        }
    }

    // Simple relay server approach
    fun connectViaRelay() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔄 Connecting via relay server..."
                    )
                }

                // Connect to a public relay server (you'd need to set this up)
                val relayServer = "your-relay-server.com" // Replace with actual server
                val relayPort = 80 // HTTP port is usually open

                val socket = Socket()
                socket.connect(InetSocketAddress(relayServer, relayPort), 10000)

                // Send connection request to relay
                val output = PrintWriter(socket.getOutputStream(), true)
                output.println("CONNECT:${_uiState.value.peerIpInput}")

                setupConnection(socket)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isConnected = true,
                        connectionStatus = "✅ Connected via relay server!"
                    )
                }
                startListening()

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Relay connection failed: ${e.message}\n💡 You need to set up a relay server first"
                    )
                }
            }
        }
    }
// Add these functions to your P2PViewModel to use the discovered ports

    fun startServerOnAvailablePort() {
        viewModelScope.launch(Dispatchers.IO) {
            val availablePorts = listOf(8443, 9090, 3000, 5000) // From your test results

            for (port in availablePorts) {
                try {
                    serverSocket = ServerSocket(port)

                    // Update the port in state
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            myPort = port,
                            isServerRunning = true,
                            connectionStatus = "✅ Server started on port $port (${_uiState.value.myIp}:$port)\nWaiting for connection..."
                        )
                    }

                    // Wait for incoming connection
                    val socket = serverSocket?.accept()
                    socket?.let {
                        setupConnection(it)
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isConnected = true,
                                connectionStatus = "✅ Connected to ${socket.remoteSocketAddress}"
                            )
                        }
                        startListening()
                    }
                    return@launch // Success, exit the function

                } catch (e: Exception) {
                    // Try next port
                    continue
                }
            }

            // If we get here, no ports worked
            withContext(Dispatchers.Main) {
                _uiState.value = _uiState.value.copy(
                    connectionStatus = "❌ Could not start server on any available port"
                )
            }
        }
    }

    fun connectToAvailablePorts() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerIpOnly = _uiState.value.peerIpInput.split(":")[0]
                val testPorts = listOf(8443, 9090, 3000, 5000, 8080) // Include original port too

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "🔄 Trying to connect to $peerIpOnly on available ports..."
                    )
                }

                for (port in testPorts) {
                    try {
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                connectionStatus = "🔄 Attempting connection to $peerIpOnly:$port..."
                            )
                        }

                        val socket = Socket()
                        socket.connect(InetSocketAddress(peerIpOnly, port), 8000)

                        setupConnection(socket)
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isConnected = true,
                                connectionStatus = "✅ Connected to $peerIpOnly:$port"
                            )
                        }
                        startListening()
                        return@launch // Success!

                    } catch (e: Exception) {
                        // Try next port
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                connectionStatus = "⚠️ Port $port failed, trying next... (${e.message})"
                            )
                        }
                        kotlinx.coroutines.delay(1000) // Brief delay between attempts
                    }
                }

                // All ports failed
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Could not connect on any available port.\n💡 Try: Both devices on same WiFi or use hotspot method"
                    )
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Connection attempt failed: ${e.message}"
                    )
                }
            }
        }
    }

    // Function to get your connection details for sharing
    fun getConnectionInfo(): String {
        val ip = _uiState.value.myIp
        val port = _uiState.value.myPort
        return "$ip:$port"
    }

    // Helper function to automatically update the port
    fun useOptimalPort() {
        val optimalPort = 8443 // Most likely to work (HTTPS alternative)
        _uiState.value = _uiState.value.copy(myPort = optimalPort)
    }
    // Update the port in UI state
    fun updatePort(newPort: Int) {
        _uiState.value = _uiState.value.copy(myPort = newPort)
    }
    fun sendMessage() {
        val messageText = _uiState.value.messageInput
        if (messageText.isBlank()) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                outputStream?.println(messageText)
                withContext(Dispatchers.Main) {
                    addMessage(messageText, true)
                    _uiState.value = _uiState.value.copy(messageInput = "")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "❌ Failed to send message: ${e.message}"
                    )
                }
            }
        }
    }

    private fun addMessage(content: String, isSent: Boolean) {
        val message = Message(
            content = content,
            timestamp = dateFormat.format(Date()),
            isSent = isSent
        )
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages + message
        )
    }

    override fun onCleared() {
        super.onCleared()
        cleanup()
    }

    private fun cleanup() {
        try {
            outputStream?.close()
            inputStream?.close()
            clientSocket?.close()
            serverSocket?.close()
        } catch (e: Exception) {
            // Ignore cleanup errors
        }
    }
}