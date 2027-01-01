package com.eventtracker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eventtracker.app.R
import com.eventtracker.app.data.UserSession
import com.eventtracker.app.network.AuthApiClient
import com.eventtracker.app.ui.theme.TrackerColors
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    authApiClient: AuthApiClient,
    onAuthenticated: (UserSession) -> Unit
) {
    val scope = rememberCoroutineScope()
    var isLoginMode by remember { mutableStateOf(true) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var passwordVisible by remember { mutableStateOf(false) }
    var isHindi by remember { mutableStateOf(false) }
    var isDarkMode by remember { mutableStateOf(false) }
    var languageMenuExpanded by remember { mutableStateOf(false) }

    val pageBackground = if (isDarkMode) Color(0xFF0F172A) else TrackerColors.Background
    val cardColor = if (isDarkMode) Color(0xFF1E293B) else Color(0xFFF7F9FC)
    val inputColor = if (isDarkMode) Color(0xFF172236) else Color.White
    val borderColor = if (isDarkMode) Color(0xFF334155) else Color(0xFFD7E0EA)
    val primaryText = if (isDarkMode) Color(0xFFF8FAFC) else TrackerColors.TextPrimary
    val secondaryText = if (isDarkMode) Color(0xFFCBD5E1) else TrackerColors.TextSecondary
    val mutedText = if (isDarkMode) Color(0xFF94A3B8) else Color(0xFF536273)
    val validationMessage = if (isHindi) {
        "उपयोगकर्ता नाम कम से कम 3 अक्षर और पासवर्ड कम से कम 6 अक्षर का होना चाहिए।"
    } else {
        "Username needs 3+ characters and password needs 6+ characters."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                color = cardColor,
                shape = RoundedCornerShape(54.dp),
                border = BorderStroke(4.dp, Color.White),
                shadowElevation = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = cardColor,
                    shape = RoundedCornerShape(42.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.9f)),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Surface(
                                color = cardColor,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, borderColor),
                                shadowElevation = 4.dp,
                                modifier = Modifier.align(Alignment.CenterStart)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Surface(
                                        color = Color(0xFF22A06B),
                                        shape = CircleShape,
                                        modifier = Modifier.size(6.dp)
                                    ) {}
                                    Text(
                                        text = if (isHindi) "तैयार" else "Ready",
                                        color = mutedText,
                                        fontSize = 10.sp
                                    )
                                }
                            }

                            Box(modifier = Modifier.align(Alignment.Center)) {
                                TextButton(
                                    onClick = { languageMenuExpanded = true },
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = if (isHindi) "हिन्दी ⌄" else "English ⌄",
                                        color = primaryText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                DropdownMenu(
                                    expanded = languageMenuExpanded,
                                    onDismissRequest = { languageMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("English") },
                                        onClick = {
                                            isHindi = false
                                            languageMenuExpanded = false
                                            errorMsg = null
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("हिन्दी") },
                                        onClick = {
                                            isHindi = true
                                            languageMenuExpanded = false
                                            errorMsg = null
                                        }
                                    )
                                }
                            }

                            TextButton(
                                onClick = { isDarkMode = !isDarkMode },
                                modifier = Modifier.align(Alignment.CenterEnd),
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = if (isHindi) {
                                        if (isDarkMode) "लाइट मोड" else "डार्क मोड"
                                    } else {
                                        if (isDarkMode) "Light Mode" else "Dark Mode"
                                    },
                                    color = secondaryText,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                                Spacer(Modifier.size(5.dp))
                                Surface(
                                    color = if (isDarkMode) TrackerColors.Primary else Color(0xFFDCE4EC),
                                    shape = CircleShape,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(3.dp),
                                        contentAlignment = if (isDarkMode) Alignment.CenterEnd else Alignment.CenterStart
                                    ) {
                                        Surface(
                                            color = Color.White,
                                            shape = CircleShape,
                                            shadowElevation = 2.dp,
                                            modifier = Modifier.size(24.dp)
                                        ) {}
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(22.dp))

                        Box(
                            modifier = Modifier
                                .size(174.dp)
                                .shadow(12.dp, CircleShape)
                                .background(cardColor, CircleShape)
                                .border(9.dp, Color(0xFFECF2F8), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.logo),
                                contentDescription = if (isHindi) "इवेंट ट्रैकर लोगो" else "Event Tracker logo",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(154.dp)
                                    .clip(CircleShape)
                            )
                        }

                        Spacer(Modifier.height(20.dp))
                        Text(
                            text = "Event Tracker",
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            letterSpacing = (-1).sp
                        )
                        Text(
                            text = if (isHindi) "पंजीकरण और रिमाइंडर" else "Registration & Reminders",
                            fontSize = 16.sp,
                            color = mutedText
                        )

                        Spacer(Modifier.height(30.dp))

                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(
                                    text = if (isHindi) "फोन नंबर, ईमेल या उपयोगकर्ता नाम" else "Phone number, email or username",
                                    color = secondaryText,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(start = 12.dp)
                                )
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    placeholder = { Text(if (isHindi) "उपयोगकर्ता नाम या ईमेल" else "Username or email") },
                                    singleLine = true,
                                    shape = CircleShape,
                                    colors = authFieldColors(
                                        primaryText = primaryText,
                                        mutedText = mutedText,
                                        borderColor = borderColor,
                                        inputColor = inputColor
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(68.dp)
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(
                                    text = if (isHindi) "पासवर्ड" else "Password",
                                    color = secondaryText,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(start = 12.dp)
                                )
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    placeholder = { Text(if (isHindi) "पासवर्ड" else "Password") },
                                    singleLine = true,
                                    shape = CircleShape,
                                    visualTransformation = if (passwordVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Icon(
                                                imageVector = if (passwordVisible) {
                                                    Icons.Filled.Visibility
                                                } else {
                                                    Icons.Filled.VisibilityOff
                                                },
                                                contentDescription = if (isHindi) {
                                                    if (passwordVisible) "पासवर्ड छिपाएं" else "पासवर्ड दिखाएं"
                                                } else {
                                                    if (passwordVisible) "Hide password" else "Show password"
                                                },
                                                tint = mutedText
                                            )
                                        }
                                    },
                                    colors = authFieldColors(
                                        primaryText = primaryText,
                                        mutedText = mutedText,
                                        borderColor = borderColor,
                                        inputColor = inputColor
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(68.dp)
                                )
                            }
                        }

                        errorMsg?.let { msg ->
                            Surface(
                                color = if (isDarkMode) Color(0xFF512B30) else TrackerColors.DangerSoft,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, start = 8.dp, end = 8.dp)
                            ) {
                                Text(
                                    text = msg,
                                    fontSize = 12.sp,
                                    color = if (isDarkMode) Color(0xFFFCA5A5) else TrackerColors.Danger,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(20.dp))

                        Button(
                            onClick = {
                                val trimmedUsername = username.trim()
                                if (trimmedUsername.length < 3 || password.length < 6) {
                                    errorMsg = validationMessage
                                    return@Button
                                }
                                isLoading = true
                                errorMsg = null
                                scope.launch {
                                    val result = if (isLoginMode) {
                                        authApiClient.login(trimmedUsername, password)
                                    } else {
                                        authApiClient.register(trimmedUsername, password)
                                    }
                                    result.onSuccess { session ->
                                        onAuthenticated(session)
                                    }.onFailure { err ->
                                        errorMsg = err.message ?: "Could not authenticate."
                                    }
                                    isLoading = false
                                }
                            },
                            enabled = !isLoading,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TrackerColors.Primary,
                                contentColor = Color.White
                            ),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .height(72.dp)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Text(
                                    text = if (isLoginMode) {
                                        if (isHindi) "लॉग इन" else "Log in"
                                    } else {
                                        if (isHindi) "खाता बनाएं" else "Create account"
                                    },
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.padding(top = 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isLoginMode) {
                                    if (isHindi) "खाता नहीं है? " else "Don't have an account? "
                                } else {
                                    if (isHindi) "पहले से खाता है? " else "Already have an account? "
                                },
                                color = primaryText,
                                fontSize = 13.sp
                            )
                            TextButton(
                                onClick = {
                                    isLoginMode = !isLoginMode
                                    errorMsg = null
                                }
                            ) {
                                Text(
                                    text = if (isLoginMode) {
                                        if (isHindi) "साइन अप करें" else "Sign up"
                                    } else {
                                        if (isHindi) "साइन इन करें" else "Sign in"
                                    },
                                    color = TrackerColors.Primary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun authFieldColors(
    primaryText: Color,
    mutedText: Color,
    borderColor: Color,
    inputColor: Color
) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = primaryText,
    unfocusedTextColor = primaryText,
    focusedBorderColor = TrackerColors.Primary,
    unfocusedBorderColor = borderColor,
    focusedLabelColor = TrackerColors.Primary,
    unfocusedLabelColor = mutedText,
    focusedContainerColor = inputColor,
    unfocusedContainerColor = inputColor,
    cursorColor = TrackerColors.Primary
)
