import HorarioShared
import SwiftUI

struct LoginView: View {
    @EnvironmentObject var store: Store
    @State private var signup = false
    @State private var email = ""
    @State private var password = ""
    @State private var confirm = ""
    @State private var tried = false          // los errores se muestran después del primer intento
    @State private var showPassword = false
    @State private var name = ""
    @State private var control = ""
    @State private var busy = false
    @State private var message: String?
    @State private var isError = false

    private var mail: String { email.trimmingCharacters(in: .whitespaces).lowercased() }
    private var filled: Bool {
        !mail.isEmpty && !password.isEmpty && (!signup || (!name.trimmingCharacters(in: .whitespaces).isEmpty && !confirm.isEmpty))
    }
    private var emailError: String? {
        tried && !validEmail(mail) ? "Escribe tu correo completo, por ejemplo tucorreo\(schoolDomain)" : nil
    }
    private var passwordError: String? {
        tried && signup && password.count < minPassword ? "Mínimo \(minPassword) caracteres" : nil
    }
    /// Avisa en cuanto la confirmación ya es tan larga como la contraseña y no coincide (no a media escritura).
    private var confirmError: String? {
        signup && !confirm.isEmpty && confirm != password && (tried || confirm.count >= password.count)
            ? "Las contraseñas no coinciden" : nil
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 28) {
                VStack(spacing: 14) {
                    Image(systemName: "calendar.badge.checkmark")   // el mismo dibujo que el ícono de la app
                        .font(.system(size: 38, weight: .semibold))
                        .foregroundStyle(Theme.onPrimary)
                        .frame(width: 84, height: 84)
                        .background(Theme.primary, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                        .symbolEffect(.bounce, value: signup)
                        .accessibilityHidden(true)
                    VStack(spacing: 4) {
                        Text("Horario Escolar").font(.largeTitle.bold()).foregroundStyle(Theme.ink)
                        Text("TecNM · Tlajomulco").font(.subheadline.weight(.medium)).foregroundStyle(Theme.inkSoft)
                    }
                }
                .padding(.top, 40)

                Picker("Modo", selection: $signup.animation(.snappy)) {
                    Text("Entrar").tag(false)
                    Text("Crear cuenta").tag(true)
                }
                .pickerStyle(.segmented)
                .onChange(of: signup) { message = nil; tried = false; confirm = "" }

                VStack(spacing: 16) {
                    if signup {
                        Field(title: "Nombre completo") {
                            TextField("Como aparece en tu credencial", text: $name).textContentType(.name)
                        }
                        Field(title: "Número de control", hint: "Solo alumnos") {
                            TextField("Ej. 21240123", text: $control).keyboardType(.numberPad)
                        }
                    }
                    Field(title: "Correo institucional", error: emailError) {
                        TextField("tucorreo\(schoolDomain)", text: $email)
                            .keyboardType(.emailAddress)
                            .textContentType(.username)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                    Field(title: "Contraseña", hint: signup ? "Mínimo \(minPassword) caracteres" : nil, error: passwordError) {
                        HStack {
                            Group {
                                if showPassword { TextField("Contraseña", text: $password) } else { SecureField("Contraseña", text: $password) }
                            }
                            .textContentType(signup ? .newPassword : .password)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            Button { showPassword.toggle() } label: {
                                Image(systemName: showPassword ? "eye.slash" : "eye").foregroundStyle(Theme.inkSoft)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(showPassword ? "Ocultar contraseña" : "Mostrar contraseña")
                        }
                    }
                    if signup {
                        Field(title: "Confirmar contraseña", error: confirmError) {
                            Group {
                                if showPassword { TextField("Escríbela otra vez", text: $confirm) } else { SecureField("Escríbela otra vez", text: $confirm) }
                            }
                            .textContentType(.newPassword)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        }
                    }
                }
                .padding(18)
                .background(Theme.card, in: RoundedRectangle(cornerRadius: 22, style: .continuous))

                if let message {
                    Label(message, systemImage: isError ? "exclamationmark.circle.fill" : "envelope.fill")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(isError ? Theme.danger : Theme.primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .transition(.opacity)
                }

                VStack(spacing: 14) {
                    Button {
                        Task { await submit() }
                    } label: {
                        ZStack {
                            Text(signup ? "Crear cuenta" : "Entrar").fontWeight(.semibold).opacity(busy ? 0 : 1)
                            if busy { ProgressView().tint(Theme.onPrimary) }
                        }
                        .frame(maxWidth: .infinity, minHeight: 30)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .disabled(busy || !filled)

                    if !signup {
                        Button("Olvidé mi contraseña") { Task { await reset() } }
                            .font(.subheadline)
                            .disabled(mail.isEmpty)
                    }
                    if signup {
                        Text("Al crear tu cuenta aceptas el aviso de privacidad.")
                            .font(.caption)
                            .foregroundStyle(Theme.inkSoft)
                            .multilineTextAlignment(.center)
                    }
                    Link("Aviso de privacidad", destination: privacyURL)
                        .font(.footnote)
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 32)
            .frame(maxWidth: 480)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Theme.paper)
    }

    private func show(_ text: String, error: Bool) {
        withAnimation(.snappy) { message = text; isError = error }
    }

    private func submit() async {
        withAnimation(.snappy) { tried = true }
        guard validEmail(mail), !signup || (password.count >= minPassword && confirm == password) else { return }
        busy = true
        defer { busy = false }
        do {
            if signup {
                let entered = try await store.signUp(email: mail, password: password,
                                                     name: name.trimmingCharacters(in: .whitespaces), control: control)
                if !entered {
                    signup = false
                    show("Te enviamos un correo para confirmar tu cuenta. Confírmalo y luego entra.", error: false)
                }
            } else {
                try await store.signIn(email: mail, password: password)
            }
        } catch {
            show(error.localizedDescription, error: true)
        }
    }

    private func reset() async {
        guard validEmail(mail) else {
            show("Escribe tu correo institucional completo para recuperar tu contraseña.", error: true)
            return
        }
        do {
            try await store.resetPassword(email: mail)
            show("Si el correo existe, te llegó un enlace para cambiar tu contraseña.", error: false)
        } catch {
            show(error.localizedDescription, error: true)
        }
    }
}

/// Campo con etiqueta visible arriba (no solo el texto gris de ejemplo).
struct Field<Content: View>: View {
    let title: String
    var hint: String?
    var error: String?
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title).font(.footnote.weight(.semibold)).foregroundStyle(Theme.ink)
                Spacer()
                if let hint { Text(hint).font(.caption).foregroundStyle(Theme.inkSoft) }
            }
            content
                .padding(.horizontal, 14)
                .frame(minHeight: 48)
                .background(Theme.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay {
                    if error != nil {
                        RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Theme.danger, lineWidth: 1.5)
                    }
                }
            // El error va junto al campo, no solo arriba o abajo de todo el formulario.
            if let error {
                Text(error).font(.caption.weight(.medium)).foregroundStyle(Theme.danger)
            }
        }
    }
}

/// El alumno escribe el código de su grupo y elige qué clases lleva (cubre a los irregulares).
struct JoinView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var found: RGrupo?
    @State private var picked: Set<UUID> = []
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        TextField("Código del grupo", text: $code)
                            .font(.title3.weight(.semibold).monospaced())
                            .textInputAutocapitalization(.characters)
                            .autocorrectionDisabled()
                            .submitLabel(.search)
                            .onSubmit { Task { await search() } }
                        if busy && found == nil { ProgressView() }
                    }
                    Button("Buscar grupo") { Task { await search() } }
                        .disabled(code.isEmpty || busy)
                } footer: {
                    if let error {
                        Label(error, systemImage: "exclamationmark.circle.fill").foregroundStyle(Theme.danger)
                    } else {
                        Text("Te lo da tu coordinación. Si llevas materias de otro grupo, después cargas también ese código y eliges solo esas.")
                    }
                }
                .listRowBackground(Theme.card)

                if let g = found {
                    Section {
                        ForEach(g.clases, id: \.id) { c in
                            Toggle(isOn: Binding(get: { picked.contains(c.id) },
                                                 set: { if $0 { picked.insert(c.id) } else { picked.remove(c.id) } })) {
                                SubjectRow(subject: c.subject)
                            }
                        }
                    } header: {
                        Text("\(g.nombre) · ¿cuáles llevas?")
                    }
                    .listRowBackground(Theme.card)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Cargar horario")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(picked.isEmpty ? "Agregar" : "Agregar \(picked.count)") {
                        Task {
                            busy = true
                            do { try await store.enroll(Array(picked)); dismiss() } catch { self.error = error.localizedDescription }
                            busy = false
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(picked.isEmpty || busy)
                }
            }
        }
    }

    private func search() async {
        busy = true
        defer { busy = false }
        do {
            let g = try await store.group(code: code.trimmingCharacters(in: .whitespaces).uppercased())
            withAnimation(.snappy) {
                found = g
                picked = Set(g?.clases.map(\.id) ?? [])
            }
            error = g == nil ? "No hay ningún grupo con ese código. Revisa que esté bien escrito." : nil
        } catch {
            self.error = error.localizedDescription
        }
    }
}
