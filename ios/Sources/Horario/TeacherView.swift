@preconcurrency import AVFoundation
import HorarioShared
import SwiftUI

/// Hoy (con su semana en el selector de días) y sus grupos.
struct TeacherView: View {
    var body: some View {
        TabView {
            ScheduleView()
                .tabItem { Label("Hoy", systemImage: "calendar") }
            GroupsView()
                .tabItem { Label("Grupos", systemImage: "person.3") }
        }
    }
}

struct GroupsView: View {
    @EnvironmentObject var store: Store

    var body: some View {
        NavigationStack {
            List(store.classes) { c in
                NavigationLink { ClassDetail(subject: c) } label: { SubjectRow(subject: c) }
                    .listRowBackground(Theme.card)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .refreshable { await store.sync() }
            .overlay {
                if store.classes.isEmpty {
                    ContentUnavailableView("Sin grupos", systemImage: "person.3",
                                           description: Text("Cuando el administrador te asigne clases, aparecerán aquí."))
                }
            }
            .navigationTitle("Grupos")
            .toolbar { AccountMenu() }
        }
    }
}

struct ClassDetail: View {
    @EnvironmentObject var store: Store
    let subject: Subject
    @State private var students: [Profile] = []
    @State private var writingNotice = false
    @State private var writingHomework = false

    private var notices: [Notice] { store.notices.filter { $0.clase_id == subject.id } }
    private var homework: [TaskItem] { store.tasks.filter { $0.school == true && $0.subjectID == subject.id }.sorted { $0.due < $1.due } }

    var body: some View {
        List {
            Section("Horario") {
                Label(scheduleSummary(subject.slots), systemImage: "clock")
                    .foregroundStyle(Theme.ink)
            }
            .listRowBackground(Theme.card)
            Section("Avisos") {
                if notices.isEmpty { Text("Sin avisos próximos").foregroundStyle(Theme.inkSoft) }
                ForEach(notices) { n in
                    NoticeCard(notice: n, subject: nil)
                        .listRowInsets(EdgeInsets(top: 4, leading: 8, bottom: 4, trailing: 8))
                        .swipeActions {
                            Button("Borrar", systemImage: "trash", role: .destructive) { run { try await store.deleteNotice(n.id) } }
                        }
                }
            }
            .listRowBackground(Theme.card)
            Section("Tareas") {
                if homework.isEmpty { Text("Sin tareas").foregroundStyle(Theme.inkSoft) }
                ForEach(homework) { t in
                    VStack(alignment: .leading) {
                        Text(t.title).foregroundStyle(Theme.ink)
                        Text("Entrega: \(t.due.formatted(date: .abbreviated, time: .shortened))")
                            .font(.caption).foregroundStyle(t.due < .now ? Theme.danger : Theme.inkSoft)
                    }
                    .swipeActions {
                        Button("Borrar", systemImage: "trash", role: .destructive) { run { try await store.deleteHomework(t.id) } }
                    }
                }
            }
            .listRowBackground(Theme.card)
            Section("Alumnos (\(students.count))") {
                ForEach(students, id: \.self) { p in
                    HStack {
                        Text(p.nombre).foregroundStyle(Theme.ink)
                        Spacer()
                        if let c = p.num_control { Text(c).font(.caption.monospacedDigit()).foregroundStyle(Theme.inkSoft) }
                    }
                }
            }
            .listRowBackground(Theme.card)
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle(subject.name + (subject.group.map { " · \($0)" } ?? ""))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            Menu {
                Button("Aviso", systemImage: "megaphone") { writingNotice = true }
                Button("Tarea", systemImage: "checklist") { writingHomework = true }
            } label: {
                Label("Nuevo", systemImage: "plus")
            }
        }
        .sheet(isPresented: $writingNotice) { NoticeForm(targets: [subject.id]) }
        .sheet(isPresented: $writingHomework) { HomeworkForm(targets: [subject.id]) }
        .task { students = (try? await store.students(of: subject.id)) ?? [] }
        .refreshable {
            await store.sync()
            students = (try? await store.students(of: subject.id)) ?? students
        }
    }

    private func run(_ action: @escaping () async throws -> Void) {
        Task {
            do { try await action() } catch { store.alert = error.localizedDescription }
        }
    }
}

/// Elige a qué clases (grupos) va algo. Plegado solo muestra el resumen ("Para: BD · 5A").
struct ClassPicker: View {
    @EnvironmentObject var store: Store
    @Binding var picked: Set<UUID>
    @State private var open = false

    private var summary: String {
        let names = store.classes.filter { picked.contains($0.id) }.map { $0.name + ($0.group.map { " · \($0)" } ?? "") }
        switch names.count {
        case 0: return "Elige a quién"
        case 1: return names[0]
        default: return "\(names.count) grupos"
        }
    }

    var body: some View {
        Section {
            DisclosureGroup(isExpanded: $open.animation(.snappy)) {
                ForEach(store.classes) { c in
                    Toggle(c.name + (c.group.map { " · \($0)" } ?? ""), isOn: Binding(
                        get: { picked.contains(c.id) },
                        set: { if $0 { picked.insert(c.id) } else { picked.remove(c.id) } }))
                }
            } label: {
                LabeledContent("Para") {
                    Text(summary).foregroundStyle(picked.isEmpty ? Theme.danger : Theme.ink).lineLimit(1)
                }
            }
        }
        .listRowBackground(Theme.card)
        .onAppear { if picked.isEmpty { open = true } }
    }
}

/// Aviso a los alumnos: primero el tipo, y solo aparece lo que ese tipo necesita.
struct NoticeForm: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State var targets: Set<UUID>
    @State private var tipo = "tarde"
    @State private var minutes = 10
    @State private var date = Date.now
    @State private var room: RAula?
    @State private var rooms: [RAula] = []
    @State private var text = ""
    @State private var addNote = false
    @State private var busy = false

    private let kinds = [("sin_clase", "No habrá clase", "xmark.circle"), ("tarde", "Llego tarde", "clock.badge.exclamationmark"),
                         ("receso", "Receso", "cup.and.saucer"), ("cambio_aula", "Cambio de aula", "arrow.triangle.swap"),
                         ("mensaje", "Mensaje", "text.bubble")]

    private var usesMinutes: Bool { tipo == "tarde" || tipo == "receso" }
    private var valid: Bool {
        !targets.isEmpty && (tipo != "mensaje" || !text.isEmpty) && (tipo != "cambio_aula" || room != nil)
    }

    /// Así lo verán los alumnos.
    private var preview: Notice {
        Notice(id: UUID(), clase_id: UUID(), tipo: tipo, fecha: dayString(date), minutos: usesMinutes ? minutes : nil,
               texto: text.isEmpty ? (tipo == "mensaje" ? "Escribe tu mensaje…" : nil) : text,
               aula: tipo == "cambio_aula" ? room.map { Name(nombre: $0.nombre) } : nil)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("¿Qué quieres avisar?") {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 8)], spacing: 8) {
                        ForEach(kinds, id: \.0) { k in
                            let on = tipo == k.0
                            Button { withAnimation(.snappy) { tipo = k.0 } } label: {
                                VStack(spacing: 6) {
                                    Image(systemName: k.2).font(.title3)
                                    Text(k.1).font(.caption.weight(.semibold)).multilineTextAlignment(.center)
                                }
                                .frame(maxWidth: .infinity, minHeight: 70)
                                .foregroundStyle(on ? Theme.onPrimary : Theme.ink)
                                .background(on ? Theme.primary : Theme.raised, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .padding(.vertical, 4)
                }
                .listRowBackground(Theme.card)

                if usesMinutes {
                    Section(tipo == "tarde" ? "¿Cuánto tarde?" : "¿De cuánto es el receso?") {
                        Picker("Minutos", selection: $minutes) {
                            ForEach(Array(stride(from: 5, through: 60, by: 5)), id: \.self) { Text("\($0) min").tag($0) }
                        }
                        .pickerStyle(.wheel)
                        .labelsHidden()
                        .frame(height: 120)
                        .sensoryFeedback(.selection, trigger: minutes)
                    }
                    .listRowBackground(Theme.card)
                }
                if tipo == "cambio_aula" {
                    Section {
                        Picker("Aula nueva", selection: $room) {
                            Text("Elige").tag(RAula?.none)
                            ForEach(rooms, id: \.self) { Text($0.nombre).tag(Optional($0)) }
                        }
                    }
                    .listRowBackground(Theme.card)
                }
                if tipo == "mensaje" {
                    Section("Mensaje") {
                        TextField("Escribe el mensaje", text: $text, axis: .vertical).lineLimit(2...6)
                    }
                    .listRowBackground(Theme.card)
                }

                ClassPicker(picked: $targets)

                Section {
                    DatePicker("Día", selection: $date, in: Date.now..., displayedComponents: .date)
                    if tipo != "mensaje" {
                        if addNote {
                            TextField("Nota (opcional)", text: $text, axis: .vertical)
                        } else {
                            Button("Agregar una nota", systemImage: "plus") { withAnimation(.snappy) { addNote = true } }
                        }
                    }
                }
                .listRowBackground(Theme.card)

                Section("Tus alumnos verán") {
                    NoticeCard(notice: preview, subject: nil)
                        .listRowInsets(EdgeInsets())
                }
                .listRowBackground(Color.clear)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .safeAreaInset(edge: .bottom) {
                Button {
                    Task {
                        busy = true
                        do {
                            try await store.sendNotice(tipo: tipo, to: Array(targets), date: date,
                                                       minutes: usesMinutes ? minutes : nil,
                                                       room: tipo == "cambio_aula" ? room?.id : nil, text: text)
                            store.showToast("Aviso enviado")
                            dismiss()
                        } catch {
                            store.alert = error.localizedDescription
                        }
                        busy = false
                    }
                } label: {
                    Text("Enviar aviso").fontWeight(.semibold).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(!valid || busy)
                .padding(.horizontal, 20)
                .padding(.vertical, 10)
                .background(Theme.paper)
            }
            .navigationTitle("Aviso")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
            }
            .task { rooms = (try? await store.rooms()) ?? [] }
        }
    }
}

struct HomeworkForm: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State var targets: Set<UUID>
    @State private var title = ""
    @State private var due = Calendar.current.date(byAdding: .day, value: 7, to: .now)!
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("¿Qué deben hacer?", text: $title, axis: .vertical)
                    DatePicker("Entrega", selection: $due, in: Date.now...)
                }
                .listRowBackground(Theme.card)
                ClassPicker(picked: $targets)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Tarea")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Enviar") {
                        Task {
                            busy = true
                            do { try await store.sendHomework(title: title, due: due, to: Array(targets)); dismiss() } catch {
                                store.alert = error.localizedDescription
                            }
                            busy = false
                        }
                    }
                    .disabled(title.trimmingCharacters(in: .whitespaces).isEmpty || targets.isEmpty || busy)
                }
            }
        }
    }
}

// MARK: - Escanear QR del aula

struct ScanView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack {
            QRScanner { code in
                dismiss()
                Task { await store.markAttendance(qrToken(code)) }
            }
            .ignoresSafeArea()

            RoundedRectangle(cornerRadius: 28, style: .continuous)
                .strokeBorder(.white, lineWidth: 4)
                .frame(width: 250, height: 250)
                .shadow(radius: 8)

            VStack {
                HStack {
                    Spacer()
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").font(.headline).padding(12).background(.ultraThinMaterial, in: Circle())
                    }
                }
                Spacer()
                Text("Apunta al QR del aula")
                    .font(.headline)
                    .padding(.horizontal, 20).padding(.vertical, 12)
                    .background(.ultraThinMaterial, in: Capsule())
            }
            .padding(24)
        }
        .background(.black)
    }
}

struct QRScanner: UIViewControllerRepresentable {
    var onCode: (String) -> Void

    func makeUIViewController(context: Context) -> ScannerController {
        let c = ScannerController()
        c.onCode = onCode
        return c
    }

    func updateUIViewController(_ controller: ScannerController, context: Context) {}
}

final class ScannerController: UIViewController {
    var onCode: ((String) -> Void)?
    private let session = AVCaptureSession()
    private let preview = AVCaptureVideoPreviewLayer()

    override func viewDidLoad() {
        super.viewDidLoad()
        guard let camera = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: camera),
              session.canAddInput(input) else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        preview.session = session
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { s.startRunning() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { s.stopRunning() }
    }
}

extension ScannerController: @preconcurrency AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard let code = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue, let done = onCode else { return }
        onCode = nil   // un solo escaneo
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        done(code)
    }
}
