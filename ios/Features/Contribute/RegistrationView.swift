import SwiftUI
import LisaCore

/// Registro nativo: los mismos datos y consentimientos que `lisa.iscit.com.mx/registro.html`.
/// Si la persona ya se registró en la web con la misma cuenta de Google, la app no muestra esto.
struct RegistrationView: View {
    enum Mode { case new, consentUpdate, becomeSigner }
    let mode: Mode

    @Environment(ContributionStore.self) private var store
    @Environment(AuthManager.self) private var auth
    @State private var form = RegistrationForm()
    @State private var sending = false
    @State private var error: String?

    var body: some View {
        Form {
            Section {
                Text(intro).font(.subheadline).foregroundStyle(Brand.muted)
            }

            Section("Cómo quieres participar") {
                Picker("Participación", selection: $form.ruta) {
                    Text(RegistrationForm.Ruta.signante.title).tag(RegistrationForm.Ruta.signante)
                    Text(RegistrationForm.Ruta.ambos.title).tag(RegistrationForm.Ruta.ambos)
                }
                .pickerStyle(.inline)
                .labelsHidden()
                if form.ruta == .ambos {
                    Picker("Aportación que te interesa", selection: $form.monto) {
                        Text("$20 MXN").tag("20"); Text("$50 MXN").tag("50")
                        Text("$100 MXN").tag("100"); Text("Otro monto").tag("otro")
                    }
                    Text("Aún no cobramos nada. Te avisaremos cuando abran los pagos.").font(.footnote).foregroundStyle(Brand.muted)
                }
            }

            Section("Perfil") {
                TextField("Nombre", text: $form.nombre).textContentType(.name)
                Picker("Estado donde vives", selection: $form.estado) {
                    Text("Elige").tag("")
                    ForEach(RegistrationForm.estados, id: \.self) { Text($0).tag($0) }
                }
                optionPicker("Rango de edad", RegistrationForm.edades, $form.edad)
                optionPicker("Tu relación con la LSM", RegistrationForm.relaciones, $form.relacion)
                optionPicker("Años usando LSM", RegistrationForm.anios, $form.anios)
                optionPicker("Mano dominante", RegistrationForm.manos, $form.mano)
                TextField("Comunidad o asociación (opcional)", text: $form.comunidad)
                Toggle("Tengo 18 años o más", isOn: $form.mayorDeEdad)
            }

            Section {
                consent(.privacy, "Aviso de privacidad",
                        "Leí el aviso de privacidad integral y acepto el tratamiento de mis datos para las finalidades necesarias.",
                        link: ("Leer el aviso", "privacidad"))
                consent(.imageTraining, "Uso de mis señas para entrenar a LISA",
                        "Doy mi consentimiento expreso para que ISC guarde y use los puntos de cuerpo y manos que la app calcula en mi teléfono al grabar mis señas, solo para investigar, entrenar y evaluar los modelos de LISA Mx. La app no guarda ni envía video ni fotos.",
                        link: ("Leer el consentimiento", "consentimiento"))
                consent(.contributionTerms, "Términos de contribución",
                        "Acepto los términos de contribución, incluida la licencia no exclusiva y gratuita sobre mis tomas.",
                        link: ("Leer los términos", "terminos"))
            } header: {
                Text("Obligatorio")
            }

            Section {
                consent(.publicCredit, "Reconocimiento público", "Pueden mencionar mi nombre entre las personas que apoyan a LISA Mx.")
                consent(.newsletter, "Avisos por correo", "Quiero recibir noticias del lanzamiento y de nuevas palabras.")
            } header: {
                Text("Opcional")
            } footer: {
                Text("Puedes retirar tu participación cuando quieras desde «Mi contribución». Versión del aviso: \(store.rules.consentVersion).")
            }

            Section {
                if let error { Text(error).foregroundStyle(Brand.red) }
                Button {
                    Task { await submit() }
                } label: {
                    HStack { Spacer(); if sending { ProgressView() } else { Text("Aceptar y continuar").bold() }; Spacer() }
                }
                .disabled(sending)
            }
        }
        .scrollContentBackground(.hidden)
        .onAppear {
            if form.nombre.isEmpty, let n = auth.displayName { form.nombre = n }
            if mode == .becomeSigner { form.ruta = .ambos }
        }
    }

    private var intro: String {
        switch mode {
        case .new: return "Un registro breve para que tus tomas cuenten. Solo personas mayores de 18 años."
        case .consentUpdate: return "Actualizamos el aviso de privacidad o el consentimiento. Revísalos y confirma tus datos para seguir grabando."
        case .becomeSigner: return "Para grabar señas, confirma tus datos y acepta el uso de tus señas y los términos de contribución."
        }
    }

    private func optionPicker(_ title: String, _ options: [RegistrationForm.Option], _ value: Binding<String>) -> some View {
        Picker(title, selection: value) {
            Text("Elige").tag("")
            ForEach(options) { Text($0.title).tag($0.value) }
        }
    }

    private func consent(_ c: RegistrationForm.Consent, _ title: String, _ text: String, link: (String, String)? = nil) -> some View {
        Toggle(isOn: Binding(get: { form.consents.contains(c) },
                             set: { on in if on { form.consents.insert(c) } else { form.consents.remove(c) } })) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.body.weight(.semibold))
                Text(text).font(.footnote).foregroundStyle(Brand.muted)
                if let link { Link(link.0, destination: AppConfig.legal(link.1)).font(.footnote) }
            }
        }
    }

    private func submit() async {
        if let p = form.problem { error = p; return }
        sending = true; defer { sending = false }
        error = nil
        if !(await store.register(form)) { error = store.errorMessage }
    }
}
