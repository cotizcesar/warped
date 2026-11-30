package com.warped.data.local.musicgen

import com.warped.data.local.imagegen.L10n
import com.warped.data.local.imagegen.TemplateOption
import com.warped.data.local.imagegen.TemplateQuestion
import java.util.Locale

/**
 * Guided on-device MusicGen template with English music-caption recipes (what
 * MusicGen's T5 encoder understands best) and recommended clip duration.
 */
data class MusicTemplate(
    val id: String,
    val title: L10n,
    val description: L10n,
    val questions: List<TemplateQuestion>,
    val recipe: String,
    val recommendedDurationSec: Int = 5,
) {
    fun buildPrompt(answers: Map<String, String>): String {
        var out = recipe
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

private fun mo(en: String, es: String, value: String = en.lowercase()) = TemplateOption(L10n(en, es), value)

private fun mq(
    id: String,
    en: String,
    es: String,
    phEn: String,
    phEs: String,
    default: String,
    options: List<TemplateOption> = emptyList(),
) = TemplateQuestion(id, L10n(en, es), L10n(phEn, phEs), options, default)

/** Curated library of 10 interactive Music Generation templates (EN + ES). */
object MusicTemplates {
    val ALL: List<MusicTemplate> = listOf(
        MusicTemplate(
            id = "lofi_study",
            title = L10n("Lo-Fi study beat", "Beat Lo-Fi para estudiar"),
            description = L10n(
                "Warm electric piano chords, dusty hip-hop drums & chill vibe.",
                "Acordes cálidos de piano eléctrico, batería suave y vibra relajante.",
            ),
            questions = listOf(
                mq(
                    "instrument", "Lead instrument?", "¿Instrumento principal?",
                    "Rhodes piano, jazz guitar…", "Piano Rhodes, guitarra jazz…",
                    "warm Rhodes electric piano",
                    listOf(
                        mo("Rhodes piano", "Piano Rhodes", "warm Rhodes electric piano"),
                        mo("Jazz guitar", "Guitarra jazz", "mellow clean jazz guitar"),
                        mo("Soft flute", "Flauta suave", "dreamy mellow flute melody"),
                    ),
                ),
                mq(
                    "vibe", "Atmosphere?", "¿Ambiente?",
                    "Rainy night, sunny café…", "Noche lluviosa, café soleado…",
                    "cozy rainy night with subtle vinyl crackle",
                    listOf(
                        mo("Rainy night", "Noche con lluvia", "cozy rainy night with subtle vinyl crackle"),
                        mo("Sunny café", "Café soleado", "bright morning coffee shop vibe"),
                        mo("Late midnight", "Medianoche", "deep late night chill vibe"),
                    ),
                ),
            ),
            recipe = "chill lo-fi hip hop study beat, {instrument}, {vibe}, relaxed dusty boom bap drums, warm bassline, 80 BPM, instrumental",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "cinematic",
            title = L10n("Cinematic trailer", "Tráiler cinematográfico"),
            description = L10n(
                "Epic orchestral strings, bold brass swells & movie percussion.",
                "Cuerdas orquestales épicas, metales intensos y percusión de cine.",
            ),
            questions = listOf(
                mq(
                    "mood", "Scene mood?", "¿Emoción de la escena?",
                    "Heroic, mysterious, emotional…", "Heroica, misteriosa, emotiva…",
                    "heroic uplifting",
                    listOf(
                        mo("Heroic", "Heroica", "heroic uplifting"),
                        mo("Suspense", "Suspenso", "dark tense suspenseful"),
                        mo("Emotional", "Emotiva", "heartfelt soaring emotional"),
                    ),
                ),
                mq(
                    "instruments", "Main orchestra focus?", "¿Foco orquestal?",
                    "Strings & horns, taiko drums…", "Cuerdas y cornos, tambores épicos…",
                    "soaring strings, french horns and deep taiko percussion",
                    listOf(
                        mo("Full orchestra", "Orquesta completa", "soaring strings, french horns and deep taiko percussion"),
                        mo("Solo piano & strings", "Piano y cuerdas", "expressive grand piano with sweeping cello and violins"),
                        mo("Sci-fi hybrid", "Híbrido Sci-Fi", "hybrid orchestral strings with pulsing cinematic synths"),
                    ),
                ),
            ),
            recipe = "{mood} cinematic film score, {instruments}, wide dramatic movie soundtrack production, rich orchestral reverb",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "synthwave",
            title = L10n("80s Synthwave", "Synthwave de los 80"),
            description = L10n(
                "Retro neon analog synths, driving bass & punchy 80s drums.",
                "Sintetizadores analógicos retro neón, bajo potente y batería de los 80.",
            ),
            questions = listOf(
                mq(
                    "tempo", "Energy level?", "¿Nivel de energía?",
                    "Cruising, high-speed chase…", "Paseo nocturno, alta velocidad…",
                    "driving 115 BPM night cruise",
                    listOf(
                        mo("Night cruise", "Paseo nocturno", "driving 115 BPM night cruise"),
                        mo("Neon overdrive", "Alta velocidad", "high energy 130 BPM outrun synthwave"),
                        mo("Dreamy retro", "Retro soñador", "slow dreamy 92 BPM chillwave"),
                    ),
                ),
            ),
            recipe = "retro 1980s synthwave track, {tempo}, lush analog Juno pads, sparkling synth arpeggios, punchy gated reverb snare, pulsing bassline",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "ambient_focus",
            title = L10n("Ambient focus", "Ambiente para concentración"),
            description = L10n(
                "Floating atmospheric pads & calm minimalist soundscape.",
                "Capas atmosféricas suaves y paisaje sonoro minimalista.",
            ),
            questions = listOf(
                mq(
                    "texture", "Sound texture?", "¿Textura sonora?",
                    "Space drift, forest breeze…", "Deriva espacial, brisa de bosque…",
                    "ethereal shimmering synth pads and soft felt piano",
                    listOf(
                        mo("Deep space", "Espacio profundo", "ethereal shimmering cosmic pads with warm sub drones"),
                        mo("Soft piano", "Piano suave", "minimalist felt piano notes over airy ambient pads"),
                        mo("Zen chimes", "Campanas zen", "calm meditative glass chimes and gentle harmonic swells"),
                    ),
                ),
            ),
            recipe = "peaceful ambient focus music, {texture}, no drums, serene slow harmonic evolution, calming spatial reverb",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "acoustic_chill",
            title = L10n("Acoustic chill", "Acústico relajado"),
            description = L10n(
                "Warm fingerpicked guitar, soft shaker & cozy indie folk.",
                "Guitarra acústica cálida, percusión sutil y estilo indie folk.",
            ),
            questions = listOf(
                mq(
                    "style", "Guitar vibe?", "¿Estilo de guitarra?",
                    "Campfire folk, sunny beach…", "Folk de fogata, playa soleada…",
                    "warm fingerpicked acoustic guitar and soft ukulele",
                    listOf(
                        mo("Indie folk", "Indie folk", "warm fingerpicked acoustic guitar and gentle cello"),
                        mo("Beach sunset", "Atardecer playa", "breezy nylon string guitar with light shaker percussion"),
                        mo("Morning coffee", "Café de mañana", "bright cheerful acoustic guitar strumming and soft piano"),
                    ),
                ),
            ),
            recipe = "cozy acoustic indie instrumental, {style}, intimate natural studio recording, uplifting warm melody, 95 BPM",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "edm_house",
            title = L10n("Electronic / House", "Electrónica / House"),
            description = L10n(
                "Energetic four-on-the-floor club beat & bright synth hooks.",
                "Ritmo energético de club, bajos limpios y sintetizadores brillantes.",
            ),
            questions = listOf(
                mq(
                    "subgenre", "Electronic style?", "¿Subgénero?",
                    "Deep house, tropical, techno…", "Deep house, tropical, techno…",
                    "uplifting melodic deep house",
                    listOf(
                        mo("Deep house", "Deep house", "uplifting melodic deep house"),
                        mo("Tropical house", "Tropical house", "sunny tropical house with marimba synths"),
                        mo("Melodic techno", "Techno melódico", "hypnotic driving melodic techno"),
                    ),
                ),
            ),
            recipe = "{subgenre} dance track, punchy 124 BPM four-on-the-floor kick drum, crisp hi-hats, groovy bassline, euphoric synth chords, festival mix",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "chiptune",
            title = L10n("Retro game 8-bit", "Videojuego retro 8-bit"),
            description = L10n(
                "Nostalgic 8-bit / 16-bit arcade adventure soundtrack.",
                "Banda sonora nostálgica estilo consola retro de 8 y 16 bits.",
            ),
            questions = listOf(
                mq(
                    "level", "Game level type?", "¿Tipo de nivel?",
                    "Boss fight, sunny village…", "Batalla final, aldea soleada…",
                    "upbeat overworld adventure theme",
                    listOf(
                        mo("Adventure world", "Mundo aventura", "upbeat cheerful overworld adventure theme"),
                        mo("Boss battle", "Batalla final", "intense fast-paced final boss battle theme"),
                        mo("Pixel town", "Pueblo pixel", "cozy nostalgic RPG village melody"),
                    ),
                ),
            ),
            recipe = "authentic 16-bit retro video game chiptune music, {level}, catchy square wave lead melody, funky triangle bass, crisp chiptune percussion",
            recommendedDurationSec = 5,
        ),
        MusicTemplate(
            id = "jazz_lounge",
            title = L10n("Jazz lounge", "Jazz de salón"),
            description = L10n(
                "Smooth late-night saxophone, upright bass & brushed drums.",
                "Saxofón suave nocturno, contrabajo y batería con escobillas.",
            ),
            questions = listOf(
                mq(
                    "lead", "Featured soloist?", "¿Instrumento solista?",
                    "Saxophone, grand piano, trumpet…", "Saxofón, piano de cola, trompeta…",
                    "velvety tenor saxophone solo",
                    listOf(
                        mo("Saxophone", "Saxofón", "velvety tenor saxophone solo"),
                        mo("Jazz piano", "Piano jazz", "expressive lounge jazz grand piano"),
                        mo("Muted trumpet", "Trompeta suave", "cool smoky muted trumpet"),
                    ),
                ),
            ),
            recipe = "smooth late-night jazz lounge quartet, {lead}, walking upright bass, gentle brushed snare drums, warm intimate jazz club acoustic",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "latin_groove",
            title = L10n("Latin groove", "Ritmo latino"),
            description = L10n(
                "Vibrant Latin percussion, sunny bassline & danceable rhythm.",
                "Percusión latina vibrante, bajo contagioso y ritmo bailable.",
            ),
            questions = listOf(
                mq(
                    "style", "Latin rhythm?", "¿Ritmo latino?",
                    "Bossa nova, salsa, reggaeton…", "Bossa nova, salsa, reguetón…",
                    "modern upbeat reggaeton dembow groove with nylon guitar",
                    listOf(
                        mo("Reggaeton beat", "Beat reguetón", "modern upbeat reggaeton dembow groove with nylon guitar"),
                        mo("Bossa nova", "Bossa nova", "smooth Rio bossa nova with acoustic guitar and light percussion"),
                        mo("Tropical salsa", "Salsa tropical", "energetic salsa groove with congas, brass horns and piano montuno"),
                    ),
                ),
            ),
            recipe = "{style}, crisp studio percussion, groovy warm bass, catchy infectious melody, polished vibrant mix",
            recommendedDurationSec = 6,
        ),
        MusicTemplate(
            id = "podcast_jingle",
            title = L10n("Podcast jingle", "Cortinilla / Jingle"),
            description = L10n(
                "Short, catchy intro stinger for podcasts, videos or intros.",
                "Cortinilla corta y pegadiza para pódcast, videos o presentaciones.",
            ),
            questions = listOf(
                mq(
                    "tone", "Brand feel?", "¿Estilo de marca?",
                    "Modern tech, playful pop, news…", "Tecnología moderna, pop alegre, noticias…",
                    "modern crisp tech innovation",
                    listOf(
                        mo("Modern tech", "Tech moderno", "modern crisp tech innovation with bright plucks"),
                        mo("Playful indie", "Alegre indie", "playful upbeat ukulele claps and warm bass"),
                        mo("News intro", "Noticiero", "confident punchy broadcast news orchestral synth stinger"),
                    ),
                ),
            ),
            recipe = "catchy short podcast intro jingle, {tone}, energetic clean rhythm, polished commercial broadcast production, memorable hook",
            recommendedDurationSec = 4,
        ),
    )

    fun byId(id: String): MusicTemplate? = ALL.firstOrNull { it.id == id }
}
