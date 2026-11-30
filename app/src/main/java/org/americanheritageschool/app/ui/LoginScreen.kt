package org.americanheritageschool.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.launch
import org.americanheritageschool.app.R
import org.americanheritageschool.app.core.Config

private enum class FamilyMode { Closed, Email, Code }
private enum class Action { Microsoft, SendCode, VerifyCode }

/** src/app/login/page.tsx — Microsoft SSO for staff, emailed code for families. */
@Composable
fun LoginScreen() {
    val session = LocalSession.current
    val c = Ahs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Only the action in flight is disabled, so a slow Microsoft tab never
    // locks the email path (or vice versa).
    var busy by remember { mutableStateOf<Action?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(FamilyMode.Closed) }
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }

    fun run(action: Action, work: suspend () -> Unit) {
        if (busy == action) return
        busy = action; error = null
        scope.launch {
            try { work() } catch (e: Exception) { error = e.friendlyMessage() } finally { if (busy == action) busy = null }
        }
    }

    fun sendCode() {
        val e = email.trim().lowercase()
        if (!Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(e)) {
            error = "Enter the email address you used with the school."; return
        }
        run(Action.SendCode) { session.sendFamilyCode(e); mode = FamilyMode.Code }
    }

    fun verifyCode() {
        val t = code.trim()
        if (!Regex("\\d{6,8}").matches(t)) { error = "Enter the code from the email."; return }
        run(Action.VerifyCode) { session.verifyFamilyCode(email.trim().lowercase(), t) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(c.surfaceBase, c.surfaceSubtle))),
    ) {
        DotGrid(c.textMuted.copy(alpha = 0.25f))
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .background(c.surfaceElevated.copy(alpha = 0.92f), RoundedCornerShape(20.dp))
                    .border(1.dp, c.borderSubtle, RoundedCornerShape(20.dp))
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(R.drawable.patriot), contentDescription = null, modifier = Modifier.size(64.dp))
                Text(
                    "American Heritage", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, color = c.textPrimary, modifier = Modifier.padding(top = 12.dp),
                )
                Text("SCHOOLS", fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 2.8.sp, color = c.brandGold)

                VSpace(32.dp)
                OutlinedButton(
                    onClick = { run(Action.Microsoft) { session.signInWithMicrosoft() } },
                    enabled = busy != Action.Microsoft,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (busy == Action.Microsoft) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else MicrosoftLogo()
                    Text(
                        if (busy == Action.Microsoft) "Opening Microsoft…" else "Continue with Microsoft",
                        modifier = Modifier.padding(start = 12.dp), color = c.textPrimary, fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    "Use your school Microsoft account (@ahsmail.com, @ahsonline.org or @ahspatriots.org).",
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp),
                )

                Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), color = c.borderSubtle)
                    Text(
                        "PARENTS & STUDENTS", fontSize = 11.sp, letterSpacing = 1.5.sp, color = c.textSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    HorizontalDivider(Modifier.weight(1f), color = c.borderSubtle)
                }

                when (mode) {
                    FamilyMode.Closed -> TextButton(
                        onClick = { mode = FamilyMode.Email },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) { Text("Sign in with your email", fontSize = 16.sp) }

                    FamilyMode.Email -> {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        OutlinedTextField(
                            value = email, onValueChange = { email = it },
                            placeholder = { Text("you@example.com") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send, autoCorrectEnabled = false),
                            keyboardActions = KeyboardActions(onSend = { sendCode() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                        Button(
                            onClick = ::sendCode, enabled = busy != Action.SendCode,
                            colors = ButtonDefaults.buttonColors(containerColor = c.brandBlue, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp),
                        ) { Text(if (busy == Action.SendCode) "Sending code…" else "Email me a sign-in code") }
                        Text(
                            "We will send a one-time code to the address the school has on file.",
                            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }

                    FamilyMode.Code -> {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        Text(
                            buildAnnotatedString {
                                append("Enter the code we emailed to ")
                                withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = c.textPrimary)) { append(email) }
                                append(".")
                            },
                            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, textAlign = TextAlign.Center,
                        )
                        OutlinedTextField(
                            value = code, onValueChange = { v -> code = v.filter { it.isDigit() }.take(8) },
                            placeholder = { Text("123456", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center, letterSpacing = 4.sp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { verifyCode() }),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
                        )
                        Button(
                            onClick = ::verifyCode, enabled = busy != Action.VerifyCode,
                            colors = ButtonDefaults.buttonColors(containerColor = c.brandBlue, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp),
                        ) { Text(if (busy == Action.VerifyCode) "Signing in…" else "Sign in") }
                        TextButton(onClick = { mode = FamilyMode.Email; code = "" }) {
                            Text("Use a different email", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        }
                    }
                }

                error?.let {
                    Text(
                        it, color = c.brandRed, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .fillMaxWidth()
                            .background(c.brandRed.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                            .padding(12.dp),
                    )
                }

                TextButton(onClick = { context.openExternal(Config.PRIVACY_POLICY) }, modifier = Modifier.padding(top = 16.dp)) {
                    Text("Privacy Policy", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
            }
        }
    }
}

/** Errors from Supabase carry a readable `error_description`; prefer it. */
fun Throwable.friendlyMessage(): String = when (this) {
    is RestException -> error.ifBlank { description ?: message.orEmpty() }.let { if (description != null && description != it) "$it: $description" else it }
    is java.io.IOException -> "You appear to be offline. Check your connection and try again."
    else -> message ?: "Something went wrong."
}

/** The four-square Microsoft mark. */
@Composable
private fun MicrosoftLogo() {
    Canvas(Modifier.size(18.dp)) {
        val s = size.width / 2 - 1.dp.toPx()
        val g = size.width - s
        drawRect(Color(0xFFF25022), Offset(0f, 0f), Size(s, s))
        drawRect(Color(0xFF7FBA00), Offset(g, 0f), Size(s, s))
        drawRect(Color(0xFF00A4EF), Offset(0f, g), Size(s, s))
        drawRect(Color(0xFFFFB900), Offset(g, g), Size(s, s))
    }
}

/** The faint dot texture behind the sign-in card. */
@Composable
private fun DotGrid(color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val step = 24.dp.toPx()
        val r = 1.dp.toPx()
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            while (x < size.width) { drawCircle(color, r, Offset(x, y)); x += step }
            y += step
        }
    }
}
