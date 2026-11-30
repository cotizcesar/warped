package com.warped.data.local.voicegen

import com.warped.data.local.imagegen.L10n
import com.warped.data.local.imagegen.TemplateOption
import com.warped.data.local.imagegen.TemplateQuestion
import java.util.Locale

/**
 * Guided voice-generation template with localized script recipes, recommended
 * studio speaker ([recommendedStyleId]) and pacing ([recommendedSpeed]).
 */
data class VoiceTemplate(
    val id: String,
    val title: L10n,
    val description: L10n,
    val questions: List<TemplateQuestion>,
    val recipe: L10n,
    val recommendedStyleId: String = "F1",
    val recommendedSpeed: Float = 1.0f,
) {
    /** Builds the final spoken script in the active UI locale (EN or ES). */
    fun buildScript(answers: Map<String, String>, locale: Locale = Locale.getDefault()): String {
        var out = recipe.get(locale)
        questions.forEach { q ->
            val a = answers[q.id]?.trim()?.takeIf { it.isNotEmpty() } ?: q.default
            out = out.replace("{${q.id}}", a)
        }
        return out.replace(Regex("\\s+"), " ").replace(" ,", ",").trim()
    }

    fun summary(answerLabels: Map<String, String>, locale: Locale = Locale.getDefault()): String =
        buildString {
            append(title.get(locale))
            questions.forEach { q ->
                val a = answerLabels[q.id]?.trim().orEmpty()
                if (a.isNotEmpty()) append("\n\n› ").append(q.text.get(locale)).append("\n").append(a)
            }
        }
}

private fun vo(en: String, es: String) = TemplateOption(L10n(en, es), L10n(en, es).get())

private fun vq(
    id: String,
    en: String,
    es: String,
    phEn: String,
    phEs: String,
    defaultEn: String,
    defaultEs: String,
    options: List<TemplateOption> = emptyList(),
) = TemplateQuestion(
    id = id,
    text = L10n(en, es),
    placeholder = L10n(phEn, phEs),
    options = options,
    default = L10n(defaultEn, defaultEs).get(),
)

/** Curated library of 10 interactive Voice Synthesis templates (EN + ES). */
object VoiceTemplates {
    val ALL: List<VoiceTemplate> = listOf(
        VoiceTemplate(
            id = "podcast_intro",
            title = L10n("Podcast intro", "Intro de pódcast"),
            description = L10n(
                "An engaging studio opening for your show or episode.",
                "Una apertura profesional de estudio para tu pódcast o episodio.",
            ),
            questions = listOf(
                vq("show", "What is the show called?", "¿Cómo se llama tu pódcast?", "Tech Pulse, Café Nocturno…", "Pulso Tech, Café Nocturno…", "Creative Sparks", "Chispas Creativas"),
                vq("topic", "What is today's episode about?", "¿De qué trata el episodio de hoy?", "Artificial intelligence, productivity…", "Inteligencia artificial, productividad…", "building ideas on your phone", "crear ideas desde tu teléfono"),
            ),
            recipe = L10n(
                "Welcome back to {show}! In today's episode, we dive into {topic}, sharing practical insights and fresh stories you can use right away. Grab your headphones and let's get started.",
                "¡Te doy la bienvenida a {show}! En el episodio de hoy exploramos {topic}, con ideas prácticas e historias frescas para aplicar de inmediato. Ponte los audífonos y comenzamos.",
            ),
            recommendedStyleId = "M1",
            recommendedSpeed = 1.04f,
        ),
        VoiceTemplate(
            id = "audiobook",
            title = L10n("Audiobook narrator", "Narrador de audiolibro"),
            description = L10n(
                "Warm, expressive literary narration for a short scene.",
                "Narración literaria cálida y expresiva para una escena breve.",
            ),
            questions = listOf(
                vq("setting", "Where does the scene happen?", "¿Dónde ocurre la escena?", "A misty lighthouse, an old train station…", "Un faro con niebla, una antigua estación…", "a quiet coastal town at dusk", "un tranquilo pueblo costero al anochecer"),
                vq("moment", "What happens in this moment?", "¿Qué sucede en este momento?", "A letter arrives, the lights flicker on…", "Llega una carta inesperada, se encienden las luces…", "a mysterious lantern flickers in the distance", "una misteriosa linterna parpadea a lo lejos"),
            ),
            recipe = L10n(
                "Evening settled gently over {setting}. The air was still, carrying the faint scent of rain, when {moment}. Nobody spoke, yet everyone knew the story was about to change forever.",
                "La tarde cayó suavemente sobre {setting}. El aire estaba inmóvil, con un leve aroma a lluvia, cuando {moment}. Nadie dijo una palabra, pero todos sabían que la historia estaba a punto de cambiar para siempre.",
            ),
            recommendedStyleId = "M5",
            recommendedSpeed = 0.94f,
        ),
        VoiceTemplate(
            id = "news_anchor",
            title = L10n("News bulletin", "Boletín de noticias"),
            description = L10n(
                "Crisp broadcast-style breaking update or tech briefing.",
                "Resumen informativo estilo noticiero con dicción clara.",
            ),
            questions = listOf(
                vq("headline", "What is the main headline?", "¿Cuál es el titular principal?", "New local AI milestone, weekend weather…", "Nuevo hito de IA local, clima del fin de semana…", "on-device AI models now run completely offline on smartphones", "los modelos de inteligencia artificial ya corren sin conexión en teléfonos"),
                vq("detail", "Key takeaway to share?", "¿Dato clave para destacar?", "Faster speed, full privacy…", "Mayor velocidad, privacidad total…", "bringing faster responses and full privacy without cloud servers", "ofreciendo respuestas rápidas y privacidad total sin servidores en la nube"),
            ),
            recipe = L10n(
                "Good evening, here is your quick briefing. Top story today: {headline}. Experts highlight that this shift is {detail}. Stay tuned for more updates.",
                "Buenas noches, aquí tienes tu resumen informativo. Titular principal de hoy: {headline}. Los especialistas destacan que este avance está {detail}. Sigue atento para más novedades.",
            ),
            recommendedStyleId = "F4",
            recommendedSpeed = 1.02f,
        ),
        VoiceTemplate(
            id = "meditation",
            title = L10n("Calm meditation", "Meditación guiada"),
            description = L10n(
                "Slow, soothing mindfulness and breathing guidance.",
                "Guía lenta y serena de respiración y calma mental.",
            ),
            questions = listOf(
                vq("focus", "What do you want to feel?", "¿Qué sensación buscas?", "Calm, clarity, restful sleep…", "Calma, claridad, descanso profundo…", "deep calm and mental clarity", "calma profunda y claridad mental",
                    listOf(vo("Deep calm", "Calma profunda"), vo("Focus & clarity", "Enfoque y claridad"), vo("Restful sleep", "Descanso nocturno"))),
            ),
            recipe = L10n(
                "Take a slow, gentle breath in through your nose. Hold it softly for a moment, and let your shoulders drop as you breathe out. Allow {focus} to fill this quiet space around you.",
                "Toma una respiración lenta y suave por la nariz. Sostenla con calma un instante, y deja caer tus hombros al exhalar. Permite que la sensación de {focus} llene este momento de tranquilidad.",
            ),
            recommendedStyleId = "F2",
            recommendedSpeed = 0.85f,
        ),
        VoiceTemplate(
            id = "commercial_ad",
            title = L10n("Promo voiceover", "Locución comercial"),
            description = L10n(
                "Punchy voiceover for a product, app, or event.",
                "Locución directa y llamativa para un producto, app o evento.",
            ),
            questions = listOf(
                vq("product", "Product or brand name?", "¿Nombre del producto o marca?", "Aurora Coffee, Warped Studio…", "Café Aurora, Estudio Warped…", "Warped Studio", "Estudio Warped"),
                vq("benefit", "Main benefit?", "¿Beneficio principal?", "Create anywhere offline, rich roasted flavor…", "Crea en cualquier lugar sin internet, sabor artesanal…", "create images, voices, and music right in your pocket", "crear imágenes, voces y música directamente desde tu bolsillo"),
            ),
            recipe = L10n(
                "Meet {product}. Designed so you can {benefit}, effortlessly and on your own terms. Try {product} today and bring your next idea to life.",
                "Descubre {product}. Diseñado para que puedas {benefit}, sin complicaciones y a tu ritmo. Prueba {product} hoy y dale vida a tu próxima idea.",
            ),
            recommendedStyleId = "M3",
            recommendedSpeed = 1.08f,
        ),
        VoiceTemplate(
            id = "language_coach",
            title = L10n("Language coach", "Práctica de idioma"),
            description = L10n(
                "Clear, measured pronunciation to practice speaking.",
                "Pronunciación clara y pausada para practicar un idioma.",
            ),
            questions = listOf(
                vq("phrase", "Phrase or sentence to hear?", "¿Frase u oración que quieres escuchar?", "Could I have a table near the window, please?", "¿Podría reservar una mesa cerca de la ventana, por favor?", "Practice makes progress every single day.", "La práctica constante construye confianza cada día."),
            ),
            recipe = L10n(
                "Listen carefully and repeat after me: {phrase}",
                "Escucha con atención y repite después de mí: {phrase}",
            ),
            recommendedStyleId = "F1",
            recommendedSpeed = 0.88f,
        ),
        VoiceTemplate(
            id = "video_hook",
            title = L10n("Short video hook", "Gancho para Reel / TikTok"),
            description = L10n(
                "High-energy 10-second opening line for Reels or Shorts.",
                "Apertura dinámica de 10 segundos para Reels, TikTok o Shorts.",
            ),
            questions = listOf(
                vq("hook", "What surprising tip or fact?", "¿Qué dato o truco sorprendente?", "you can run AI music offline, 3 design tricks…", "puedes crear música con IA sin internet, 3 trucos de diseño…", "you can synthesize studio voiceovers completely offline on your phone", "puedes generar locuciones de estudio sin internet en tu celular"),
            ),
            recipe = L10n(
                "Stop scrolling for a second! Did you know that {hook}? Stick around for thirty seconds and I will show you exactly how it works.",
                "¡Detente un segundo! ¿Sabías que {hook}? Quédate treinta segundos y te muestro exactamente cómo funciona.",
            ),
            recommendedStyleId = "F3",
            recommendedSpeed = 1.10f,
        ),
        VoiceTemplate(
            id = "documentary",
            title = L10n("Documentary voice", "Voz de documental"),
            description = L10n(
                "Rich, authoritative narration for nature or science.",
                "Narración profunda y serena para ciencia o naturaleza.",
            ),
            questions = listOf(
                vq("subject", "What phenomenon or creature?", "¿Qué fenómeno o criatura?", "Deep ocean reefs, distant galaxies…", "Arrecifes profundos, galaxias lejanas…", "the golden light of dawn across the Andes mountains", "la luz dorada del amanecer sobre la cordillera de los Andes"),
            ),
            recipe = L10n(
                "Far beyond the noise of the modern world lies {subject}. Shaped over millions of years, every detail here follows a quiet, remarkable rhythm of nature.",
                "Más allá del ruido del mundo moderno se encuentra {subject}. Moldeado durante millones de años, cada detalle sigue aquí un ritmo silencioso y extraordinario de la naturaleza.",
            ),
            recommendedStyleId = "M2",
            recommendedSpeed = 0.92f,
        ),
        VoiceTemplate(
            id = "character_voice",
            title = L10n("Character monologue", "Monólogo de personaje"),
            description = L10n(
                "Dramatic line for a game hero, explorer, or sci-fi AI.",
                "Frase dramática para un héroe, explorador o IA futurista.",
            ),
            questions = listOf(
                vq("role", "Who is speaking?", "¿Quién habla?", "A starship captain, an ancient wizard…", "Una capitana espacial, un mago antiguo…", "a starship navigator approaching an uncharted nebula", "una navegante espacial acercándose a una nebulosa inexplorada"),
                vq("line", "Key message?", "¿Mensaje principal?", "Engage thrusters, the portal is opening…", "Activen los motores, el portal se abre…", "all systems are green, and the horizon has never looked brighter", "todos los sistemas están listos y el horizonte nunca se vio tan claro"),
            ),
            recipe = L10n(
                "Captain's log, spoken by {role}: {line}. Stay sharp, crew—history begins now.",
                "Bitácora de misión, voz de {role}: {line}. Manténganse atentos, tripulación: la historia comienza ahora.",
            ),
            recommendedStyleId = "F5",
            recommendedSpeed = 0.98f,
        ),
        VoiceTemplate(
            id = "announcement",
            title = L10n("Greeting / Voice note", "Saludo / Nota de voz"),
            description = L10n(
                "Warm personalized greeting, reminder, or birthday note.",
                "Saludo personalizado, recordatorio o mensaje especial.",
            ),
            questions = listOf(
                vq("recipient", "Who is it for?", "¿Para quién es?", "Alex, the whole team…", "Sofía, todo el equipo…", "my friend", "amigo"),
                vq("message", "What do you want to say?", "¿Qué quieres decirle?", "Happy birthday, don't forget our coffee at 5…", "Feliz cumpleaños, nos vemos para el café a las 5…", "wishing you an amazing week filled with energy and great news", "te deseo una semana increíble llena de energía y buenas noticias"),
            ),
            recipe = L10n(
                "Hey {recipient}! Just sending a quick note to say {message}. Talk soon!",
                "¡Hola {recipient}! Solo paso a dejarte un saludo rápido para decirte: {message}. ¡Hablamos pronto!",
            ),
            recommendedStyleId = "F1",
            recommendedSpeed = 1.0f,
        ),
    )

    fun byId(id: String): VoiceTemplate? = ALL.firstOrNull { it.id == id }
}
