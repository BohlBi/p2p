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
                // Versuche über Netzwerk-Interface die IP zu bekommen
                val interfaces = NetworkInterface.getNetworkInterfaces()
                for (netInterface in Collections.list(interfaces)) {
                    val addresses = netInterface.inetAddresses
                    for (addr in Collections.list(addresses)) {
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            val ip = addr.hostAddress ?: continue
                            // Mobile Daten oder WiFi IP bevorzugen
                            if (ip.startsWith("192.168.") || ip.startsWith("10.") ||
                                ip.startsWith("172.") || !ip.startsWith("127.")) {
                                withContext(Dispatchers.Main) {
                                    _uiState.value = _uiState.value.copy(myIp = ip)
                                }
                                return@launch
                            }
                        }
                    }
                }

                // Fallback: Verbindung zu externem Server simulieren
                val socket = Socket()
                socket.connect(InetSocketAddress("8.8.8.8", 80), 3000)
                val localIP = socket.localAddress.hostAddress ?: "Unknown"
                socket.close()

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(myIp = localIP)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(myIp = "Unable to get IP")
                }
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
                            connectionStatus = "Connected to ${socket.remoteSocketAddress}"
                        )
                    }
                    startListening()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "Error starting server: ${e.message}"
                    )
                }
            }
        }
    }

    fun connectToPeer() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val peerInfo = _uiState.value.peerIpInput.split(":")
                if (peerInfo.size != 2) {
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            connectionStatus = "Invalid format. Use IP:PORT"
                        )
                    }
                    return@launch
                }

                val peerIp = peerInfo[0]
                val peerPort = peerInfo[1].toIntOrNull() ?: return@launch

                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "Connecting to $peerIp:$peerPort..."
                    )
                }

                val socket = Socket()
                socket.connect(InetSocketAddress(peerIp, peerPort), 5000)

                setupConnection(socket)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isConnected = true,
                        connectionStatus = "Connected to $peerIp:$peerPort"
                    )
                }
                startListening()

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        connectionStatus = "Connection failed: ${e.message}"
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
                        connectionStatus = "Connection lost: ${e.message}"
                    )
                }
            }
        }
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
                        connectionStatus = "Failed to send message: ${e.message}"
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