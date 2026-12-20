package mx.com.iscit.lisamx.core.contribution

import kotlinx.serialization.Serializable

/**
 * Registro nativo: mismos campos, opciones y validaciones que `web/site/registro.html` y
 * `validateRegistration` en `web/api/src/shared/logic.js`. El servidor vuelve a validar todo.
 */
data class RegistrationForm(
    val ruta: Ruta = Ruta.SIGNANTE,
    val nombre: String = "",
    val estado: String = "",
    val edad: String = "",
    val relacion: String = "",
    val anios: String = "",
    val mano: String = "",
    val comunidad: String = "",
    val monto: String = "50",
    val mayorDeEdad: Boolean = false,
    val consents: Set<Consent> = emptySet(),
) {
    enum class Ruta(val raw: String, val title: String) {
        SIGNANTE("signante", "Como signante"),
        AMBOS("ambos", "Como signante y con una aportación"),
        APOYO("apoyo", "Solo con una aportación");

        val isSigner: Boolean get() = this != APOYO
    }

    data class Option(val value: String, val title: String = value)

    /** Consentimientos: id del servidor y si es obligatorio. */
    enum class Consent(val id: String) {
        PRIVACY("privacy"), IMAGE_TRAINING("image_training"), CONTRIBUTION_TERMS("contribution_terms"),
        IMAGE_PROMOTION("image_promotion"), PUBLIC_CREDIT("public_credit"), NEWSLETTER("newsletter");

        fun isRequired(ruta: Ruta): Boolean = when (this) {
            PRIVACY -> true
            IMAGE_TRAINING, CONTRIBUTION_TERMS -> ruta.isSigner
            else -> false
        }
    }

    /** Primer problema que impide enviar, con el mismo texto que el servidor; `null` si está completo. */
    val problem: String?
        get() = when {
            nombre.trim().length < 2 -> "Escribe tu nombre."
            estado !in ESTADOS -> "Elige un estado válido."
            edad.isEmpty() -> "Elige tu rango de edad."
            ruta.isSigner && relacion.isEmpty() -> "Cuéntanos tu relación con la LSM."
            !mayorDeEdad -> "Solo pueden participar personas mayores de 18 años."
            Consent.entries.any { it.isRequired(ruta) && it !in consents } -> "Faltan consentimientos obligatorios."
            else -> null
        }

    val isComplete: Boolean get() = problem == null

    /** Cuerpo de `POST /api/app/register`. */
    fun body(consentVersion: String): RegistrationBody {
        fun opt(s: String) = s.ifEmpty { null }
        return RegistrationBody(
            ruta = ruta.raw,
            perfil = RegistrationBody.Perfil(
                nombre = nombre.trim(), estado = estado, edad = edad,
                relacion = if (ruta.isSigner) opt(relacion) else null,
                anios = if (ruta.isSigner) opt(anios) else null,
                mano = if (ruta.isSigner) opt(mano) else null,
                comunidad = opt(comunidad.trim()),
                monto = if (ruta == Ruta.SIGNANTE) null else monto,
                mayorDeEdad = mayorDeEdad,
            ),
            consents = Consent.entries.map { RegistrationBody.ConsentEntry(it.id, it in consents, consentVersion) },
        )
    }

    companion object {
        val ESTADOS = listOf(
            "Aguascalientes", "Baja California", "Baja California Sur", "Campeche", "Chiapas", "Chihuahua",
            "Ciudad de México", "Coahuila", "Colima", "Durango", "Estado de México", "Guanajuato", "Guerrero",
            "Hidalgo", "Jalisco", "Michoacán", "Morelos", "Nayarit", "Nuevo León", "Oaxaca", "Puebla", "Querétaro",
            "Quintana Roo", "San Luis Potosí", "Sinaloa", "Sonora", "Tabasco", "Tamaulipas", "Tlaxcala", "Veracruz",
            "Yucatán", "Zacatecas", "Vivo fuera de México",
        )
        val EDADES = listOf("18 a 24", "25 a 34", "35 a 44", "45 a 59", "60 o más").map { Option(it) }
        val RELACIONES = listOf(
            Option("sorda", "Soy una persona sorda"), Option("hipoacusia", "Tengo hipoacusia"),
            Option("coda", "Soy hija o hijo de personas sordas"), Option("interprete", "Soy intérprete de LSM"),
            Option("estudiante", "Estoy aprendiendo LSM"), Option("otra", "Otra"),
        )
        val ANIOS = listOf("Menos de 2", "2 a 5", "6 a 10", "Más de 10", "Desde siempre").map { Option(it) }
        val MANOS = listOf(Option("derecha", "Derecha"), Option("izquierda", "Izquierda"), Option("ambas", "Ambas"))
    }
}

@Serializable
data class RegistrationBody(val ruta: String, val perfil: Perfil, val consents: List<ConsentEntry>) {
    @Serializable
    data class Perfil(
        val nombre: String,
        val estado: String,
        val edad: String,
        val relacion: String? = null,
        val anios: String? = null,
        val mano: String? = null,
        val comunidad: String? = null,
        val monto: String? = null,
        val mayorDeEdad: Boolean,
    )

    @Serializable
    data class ConsentEntry(val id: String, val granted: Boolean, val version: String)
}
