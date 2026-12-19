package com.wesal.chat

import android.content.Context
import android.provider.Settings
import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.min

private val Night = Color(0xFF08050F)
private val NightPurple = Color(0xFF160A29)
private val Violet = Color(0xFF9B4DFF)
private val Lilac = Color(0xFFD8B6FF)
private val Muted = Color(0xFFA99BB8)

/** Login/registration presentation only. Credentials are passed to MainActivity's existing phone RPC. */
@Composable
fun WesalAuthScreen(
    initialPhone: String,
    countryDial: String,
    savedDisplayName: String,
    loading: Boolean,
    errorMessage: String,
    animationsEnabled: Boolean,
    onCountryPicker: (arabic: Boolean) -> Unit,
    onShare: (arabic: Boolean) -> Unit,
    onSubmit: (signup: Boolean, phone: String, displayName: String, password: String) -> Unit,
    onRestoreBackup: () -> Unit,
    isLocalAccount: (String) -> Boolean
) {
    val context = LocalContext.current
    var language by rememberSaveable {
        mutableStateOf(context.getSharedPreferences("wesal_auth_ui", Context.MODE_PRIVATE)
            .getString("language", "ar") ?: "ar")
    }
    val arabic = language == "ar"
    var signup by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf(initialPhone) }
    var displayName by rememberSaveable { mutableStateOf(savedDisplayName) }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var showPasswordRecovery by rememberSaveable { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var appeared by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf("") }
    val reducedMotion = !animationsEnabled

    BackHandler(enabled = signup) { signup = false }

    LaunchedEffect(Unit) {
        if (!reducedMotion) delay(90)
        appeared = true
    }
    LaunchedEffect(phone) {
        if (isLocalAccount(phone) && savedDisplayName.isNotBlank()) displayName = savedDisplayName
        localError = ""
    }
    LaunchedEffect(signup) { localError = "" }

    CompositionLocalProvider(LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Night)
                .imePadding()
        ) {
            val compact = maxHeight < 690.dp
            AuthAtmosphere(animationsEnabled = animationsEnabled, modifier = Modifier.fillMaxSize())
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (compact) 22.dp else 28.dp)
                    .padding(top = 8.dp, bottom = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        TextButton(
                            onClick = { languageMenu = true },
                            modifier = Modifier
                                .semantics { contentDescription = if (arabic) "اختيار اللغة" else "Choose language" }
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = .07f))
                                .border(1.dp, Lilac.copy(alpha = .22f), CircleShape)
                        ) {
                            Text(if (arabic) "عربي  ▾" else "English  ▾", color = Color.White, fontSize = 13.sp)
                        }
                        DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                            DropdownMenuItem(text = { Text("العربية") }, onClick = {
                                language = "ar"
                                context.getSharedPreferences("wesal_auth_ui", Context.MODE_PRIVATE).edit().putString("language", language).apply()
                                languageMenu = false
                            })
                            DropdownMenuItem(text = { Text("English") }, onClick = {
                                language = "en"
                                context.getSharedPreferences("wesal_auth_ui", Context.MODE_PRIVATE).edit().putString("language", language).apply()
                                languageMenu = false
                            })
                        }
                    }
                    ScaleTap(onClick = { onShare(arabic) }) {
                        Box(
                            modifier = Modifier
                                .semantics { contentDescription = if (arabic) "مشاركة التطبيق" else "Share app" }
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = .07f))
                                .border(1.dp, Lilac.copy(alpha = .24f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            ShareGlyph(Modifier.size(19.dp), Color.White)
                        }
                    }
                }

                Spacer(Modifier.height(if (compact) 2.dp else 8.dp))
                Staggered(appeared, 0, reducedMotion) {
                    NeonHeartLogo(Modifier.size(if (compact) 92.dp else 108.dp), animationsEnabled)
                }
                Staggered(appeared, 1, reducedMotion) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("وصال", color = Color.White, fontSize = if (compact) 34.sp else 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                        Text("W E S A L", color = Lilac.copy(alpha = .9f), fontSize = 12.sp, letterSpacing = 5.sp, modifier = Modifier.padding(top = 1.dp))
                    }
                }
                Staggered(appeared, 2, reducedMotion) {
                    Text(
                        if (arabic) "مساحتك الآمنة للتواصل" else "Your safe space to connect",
                        color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = if (compact) 6.dp else 12.dp, bottom = if (compact) 12.dp else 19.dp)
                    )
                }

                Staggered(appeared, 3, reducedMotion) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(26.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xCC1A1024), Color(0xB30E0917))))
                            .border(1.dp, Brush.verticalGradient(listOf(Violet.copy(alpha = .45f), Color.White.copy(alpha = .07f))), RoundedCornerShape(26.dp))
                            .padding(horizontal = 20.dp, vertical = if (compact) 17.dp else 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            if (signup) (if (arabic) "أنشئ حسابك" else "Create your account")
                            else (if (arabic) "مرحباً بعودتك" else "Welcome back"),
                            color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (signup) (if (arabic) "ابدأ رحلتك مع وصال" else "Start your Wesal journey")
                            else (if (arabic) "سجّل دخولك برقم هاتفك" else "Sign in with your phone number"),
                            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 5.dp, bottom = 17.dp)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(Color(0xFF100A18))
                                .border(1.dp, if (phone.isNotBlank()) Violet.copy(alpha = .8f) else Color.White.copy(alpha = .13f), RoundedCornerShape(15.dp)),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { onCountryPicker(arabic) }, modifier = Modifier.semantics { contentDescription = if (arabic) "اختيار رمز الدولة" else "Country dial code" }.padding(start = 6.dp)) {
                                Text("+$countryDial  ▾", color = Lilac, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedTextField(
                                value = phone,
                                onValueChange = { phone = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' || ch == '-' || ch == '(' || ch == ')' }.take(20) },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text(if (arabic) "رقم الهاتف" else "Phone number", color = Muted.copy(alpha = .75f)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                colors = authFieldColors(),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White)
                            )
                        }
                        val normalizedPhoneForHint = CryptoManager.normalizeDigits(phone.trim())
                        if (countryDial.filter(Char::isDigit) == "20" && normalizedPhoneForHint.filter(Char::isDigit).length >= 3) {
                            val phoneLooksValid = PhoneAuthValidation.validPhoneInput(phone, countryDial)
                            Text(
                                text = if (phoneLooksValid) {
                                    if (arabic) "رقم الهاتف المصري صحيح" else "Egyptian mobile number looks valid"
                                } else {
                                    if (arabic) "رقم مصري: 11 رقمًا ويبدأ بـ 010 أو 011 أو 012 أو 015" else "Egyptian number: 11 digits, starting 010, 011, 012, or 015"
                                },
                                color = if (phoneLooksValid) Color(0xFF9BE7BD) else Color(0xFFFFC28A),
                                fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            )
                        }
                        if (signup) {
                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it.take(32) },
                                modifier = Modifier.fillMaxWidth().padding(top = 11.dp),
                                singleLine = true,
                                placeholder = { Text(if (arabic) "اسم العرض" else "Display name", color = Muted.copy(alpha = .75f)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                colors = authFieldColors(),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White)
                            )
                        } else if (phone.isNotBlank() && !isLocalAccount(phone)) {
                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it.take(32) },
                                modifier = Modifier.fillMaxWidth().padding(top = 11.dp),
                                singleLine = true,
                                placeholder = { Text(if (arabic) "اسم العرض الحالي" else "Current display name", color = Muted.copy(alpha = .75f)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                colors = authFieldColors(),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White)
                            )
                        }
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it.take(32) },
                            modifier = Modifier.fillMaxWidth().padding(top = 11.dp),
                            singleLine = true,
                            placeholder = { Text(if (arabic) "كلمة المرور" else "Password", color = Muted.copy(alpha = .75f)) },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .semantics {
                                            contentDescription = if (arabic) {
                                                if (passwordVisible) "إخفاء كلمة المرور" else "إظهار كلمة المرور"
                                            } else if (passwordVisible) "Hide password" else "Show password"
                                        }
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            if (passwordVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off
                                        ),
                                        contentDescription = null,
                                        tint = Lilac
                                    )
                                }
                            },
                            colors = authFieldColors(),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White)
                        )
                        if (!signup) {
                            TextButton(
                                onClick = { showPasswordRecovery = true },
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Text(
                                    if (arabic) "نسيت كلمة المرور؟" else "Forgot your password?",
                                    color = Lilac,
                                    fontSize = 12.sp
                                )
                            }
                            if (showPasswordRecovery) {
                                AlertDialog(
                                    onDismissRequest = { showPasswordRecovery = false },
                                    title = {
                                        Text(if (arabic) "استعادة الحساب" else "Recover your account")
                                    },
                                    text = {
                                        Text(
                                            if (arabic) {
                                                "إذا كان لديك ملف نسخة احتياطية مشفّر، يمكنك اختياره وإدخال كلمة مرور النسخة لاستعادة الحساب ومحادثاتك. هذا لا يعيد تعيين كلمة مرور الحساب. من دون كلمة المرور الأصلية أو نسخة احتياطية صالحة، لا يمكن فك مفاتيح التشفير بأمان."
                                            } else {
                                                "If you have an encrypted backup, select it and enter its backup password to restore your account and chats. This does not reset your account password. Without the original password or a valid backup, encryption keys cannot be safely recovered."
                                            }
                                        )
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            showPasswordRecovery = false
                                            onRestoreBackup()
                                        }) {
                                            Text(if (arabic) "اختيار نسخة احتياطية" else "Choose backup", color = Lilac)
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showPasswordRecovery = false }) {
                                            Text(if (arabic) "إلغاء" else "Cancel", color = Muted)
                                        }
                                    },
                                    containerColor = Color(0xFF1A1024),
                                    titleContentColor = Color.White,
                                    textContentColor = Muted
                                )
                            }
                        }
                        val shownError = localError.ifBlank { errorMessage }
                        if (shownError.isNotBlank()) {
                            Text(shownError, color = Color(0xFFFF8EAA), fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(top = 9.dp))
                        }
                        GlowButton(
                            text = if (loading) (if (arabic) "جارٍ الاتصال..." else "Connecting...")
                                else if (signup) (if (arabic) "إنشاء حساب جديد" else "Create account")
                                else (if (arabic) "تسجيل الدخول" else "Sign in"),
                            loading = loading,
                            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                            onClick = {
                                localError = ""
                                val e164 = CryptoManager.normalizePhoneE164(phone, countryDial)
                                val needsName = signup || (phone.isNotBlank() && !isLocalAccount(phone))
                                localError = when {
                                    !PhoneAuthValidation.validPhoneInput(phone, countryDial) -> if (arabic && countryDial == "20") "رقم المحمول المصري لازم يكون 11 رقمًا ويبدأ بـ 010 أو 011 أو 012 أو 015" else if (arabic) "أدخل رقم هاتف صحيحًا" else "Enter a valid phone number"
                                    e164 == null -> if (arabic) "أدخل رقم هاتف صحيحًا" else "Enter a valid phone number"
                                    !PhoneAuthValidation.validPassword(password) -> if (arabic) "كلمة المرور يجب أن تكون 4 أحرف على الأقل" else "Password must be at least 4 characters"
                                    needsName && !PhoneAuthValidation.validDisplayName(displayName) -> if (arabic) "أدخل اسم العرض (حرفان على الأقل)" else "Enter a display name (at least 2 characters)"
                                    else -> ""
                                }
                                if (localError.isBlank() && !loading) onSubmit(signup, phone, displayName, password)
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (signup) (if (arabic) "لديك حساب بالفعل؟" else "Already have an account?") else (if (arabic) "ليس لديك حساب؟" else "New to Wesal?"), color = Muted, fontSize = 12.sp)
                            TextButton(
                                onClick = {
                                    signup = !signup
                                    if (!signup && isLocalAccount(phone)) displayName = savedDisplayName
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = if (arabic) {
                                        if (signup) "العودة لتسجيل الدخول" else "الانتقال لإنشاء حساب"
                                    } else {
                                        if (signup) "Return to sign in" else "Go to create account"
                                    }
                                }
                            ) {
                                Text(if (signup) (if (arabic) "تسجيل الدخول" else "Sign in") else (if (arabic) "إنشاء حساب" else "Create account"), color = Lilac, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Staggered(appeared, 4, reducedMotion) {
                    Row(modifier = Modifier.padding(top = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        DividerGlow(Modifier.weight(1f))
                        Text(if (arabic) "أو" else "OR", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp))
                        DividerGlow(Modifier.weight(1f))
                    }
                }
                Staggered(appeared, 5, reducedMotion) {
                    Row(
                        modifier = Modifier.padding(top = 15.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text("◆", color = Violet, fontSize = 13.sp, modifier = Modifier.padding(end = 7.dp))
                        Text(if (arabic) "بياناتك محمية بتشفير آمن" else "Your information stays protected", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun authFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = Violet,
    unfocusedBorderColor = Color.White.copy(alpha = .18f),
    focusedLabelColor = Lilac,
    cursorColor = Lilac,
    focusedContainerColor = Color(0xFF100A18),
    unfocusedContainerColor = Color(0xFF100A18)
)

@Composable
private fun Staggered(visible: Boolean, index: Int, reduced: Boolean, content: @Composable () -> Unit) {
    var delayed by remember { mutableStateOf(reduced) }
    LaunchedEffect(visible, reduced) {
        if (visible && !reduced) delay(index * 100L)
        delayed = visible || reduced
    }
    AnimatedVisibility(
        visible = delayed,
        enter = androidx.compose.animation.fadeIn(tween(if (reduced) 0 else 450, easing = FastOutSlowInEasing)) +
            androidx.compose.animation.slideInVertically(tween(if (reduced) 0 else 450)) { if (reduced) 0 else it / 10 }
    ) { content() }
}

@Composable
private fun ScaleTap(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .94f else 1f, tween(130), label = "tapScale")
    Surface(
        onClick = onClick,
        modifier = Modifier.scale(scale),
        shape = CircleShape,
        color = Color.Transparent,
        interactionSource = interaction
    ) { content() }
}

@Composable
private fun GlowButton(text: String, loading: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .975f else 1f, tween(120), label = "buttonScale")
    Button(
        onClick = onClick,
        enabled = !loading,
        interactionSource = interaction,
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale }.height(54.dp)
            .drawBehind { drawRoundRect(Brush.radialGradient(listOf(Violet.copy(alpha = .28f), Color.Transparent), radius = size.width * .8f), size = Size(size.width, size.height + 18.dp.toPx()), topLeft = Offset(0f, -9.dp.toPx())) },
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F35D3), disabledContainerColor = Color(0xFF4C3470))
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
        else Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun DividerGlow(modifier: Modifier = Modifier) {
    Box(modifier.height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Violet.copy(alpha = .7f), Color.Transparent))))
}

@Composable
private fun ShareGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier) {
        val p = Path().apply {
            moveTo(size.width * .27f, size.height * .5f)
            lineTo(size.width * .7f, size.height * .27f)
            moveTo(size.width * .27f, size.height * .5f)
            lineTo(size.width * .7f, size.height * .73f)
        }
        drawPath(p, tint, style = Stroke(width = size.minDimension * .09f, cap = StrokeCap.Round))
        drawCircle(tint, size.minDimension * .15f, Offset(size.width * .23f, size.height * .5f))
        drawCircle(tint, size.minDimension * .15f, Offset(size.width * .75f, size.height * .22f))
        drawCircle(tint, size.minDimension * .15f, Offset(size.width * .75f, size.height * .78f))
    }
}

@Composable
private fun NeonHeartLogo(modifier: Modifier = Modifier, animationsEnabled: Boolean) {
    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "heartGlow")
    val pulse by if (animationsEnabled) infinite.animateFloat(0.58f, 0.9f, androidx.compose.animation.core.infiniteRepeatable(tween(2600), androidx.compose.animation.core.RepeatMode.Reverse), label = "glow") else remember { mutableStateOf(.72f) }
    Canvas(modifier) {
        val s = min(size.width, size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Brush.radialGradient(listOf(Violet.copy(alpha = .4f * pulse), Color(0x667528C6).copy(alpha = pulse), Color.Transparent), center, s * .7f), radius = s * .7f, center = center)
        val heart = Path().apply {
            moveTo(center.x, center.y + s * .31f)
            cubicTo(center.x - s * .08f, center.y + s * .21f, center.x - s * .43f, center.y - s * .01f, center.x - s * .36f, center.y - s * .23f)
            cubicTo(center.x - s * .29f, center.y - s * .45f, center.x - s * .07f, center.y - s * .37f, center.x, center.y - s * .19f)
            cubicTo(center.x + s * .12f, center.y - s * .4f, center.x + s * .37f, center.y - s * .4f, center.x + s * .39f, center.y - s * .18f)
            cubicTo(center.x + s * .41f, center.y + s * .01f, center.x + s * .12f, center.y + s * .23f, center.x, center.y + s * .31f)
            close()
        }
        drawPath(heart, Brush.linearGradient(listOf(Color(0xFFF1D9FF), Color(0xFFB968FF), Color(0xFF6E20C9)), Offset(center.x - s * .3f, center.y - s * .3f), Offset(center.x + s * .25f, center.y + s * .32f)))
        val highlight = Path().apply {
            moveTo(center.x - s * .26f, center.y - s * .2f)
            cubicTo(center.x - s * .2f, center.y - s * .34f, center.x - s * .05f, center.y - s * .32f, center.x - s * .01f, center.y - s * .19f)
        }
        drawPath(highlight, Color.White.copy(alpha = .74f), style = Stroke(width = s * .018f, cap = StrokeCap.Round))
        drawPath(heart, Color(0xFFDDB5FF).copy(alpha = .72f), style = Stroke(width = s * .012f))
    }
}

@Composable
private fun AuthAtmosphere(animationsEnabled: Boolean, modifier: Modifier = Modifier) {
    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "backgroundDrift")
    val drift by if (animationsEnabled) infinite.animateFloat(-12f, 12f, androidx.compose.animation.core.infiniteRepeatable(tween(9000), androidx.compose.animation.core.RepeatMode.Reverse), label = "drift") else remember { mutableStateOf(0f) }
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF10091B), Night, Color(0xFF090610))))
        drawCircle(Brush.radialGradient(listOf(Color(0x663F146A), Color.Transparent), radius = size.width * .76f), size.width * .76f, Offset(size.width * .82f + drift, size.height * .22f))
        drawCircle(Brush.radialGradient(listOf(Color(0x444F1B80), Color.Transparent), radius = size.width * .63f), size.width * .63f, Offset(size.width * .05f - drift, size.height * .7f))
        repeat(3) { i ->
            val y = size.height * (.72f + i * .06f)
            val wave = Path().apply {
                moveTo(0f, y)
                cubicTo(size.width * .27f, y - size.height * .15f, size.width * .61f, y + size.height * .12f, size.width, y - size.height * .08f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(wave, Brush.verticalGradient(listOf(Color(0x164F1980), Color.Transparent), startY = y - size.height * .1f, endY = size.height), alpha = .35f - i * .07f)
        }
    }
}

/** True when Android's animator scale has not been turned off by the user. */
fun authAnimationsEnabled(context: Context): Boolean {
    if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return false
    return try {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    } catch (_: Exception) { true }
}
