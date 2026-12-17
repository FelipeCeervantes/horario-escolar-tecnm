import HorarioShared
import SwiftUI

struct TasksView: View {
    @EnvironmentObject var store: Store
    @State private var editing: TaskItem?
    @State private var filter: UUID?
    @State private var connecting = false
    @State private var opened: TaskItem?
    @State private var showDone = false
    @State private var scope: TaskScope?         // grupo elegido en el resumen de arriba (nil = todas)
    @Environment(\.openURL) private var openURL

    /// Cuántas pendientes hay atrasadas, de esta semana y de más adelante.
    private func pendingCounts(_ groups: [Bucket: [TaskItem]]) -> [TaskScope: Int] {
        var r: [TaskScope: Int] = [:]
        for (b, items) in groups { if let s = b.scope { r[s, default: 0] += items.count } }
        return r
    }

    private var visible: [TaskItem] {
        store.tasks
            .filter { filter == nil || $0.subjectID == filter }
            .sorted { $0.due < $1.due }
    }

    private func toggle(_ t: TaskItem) {
        var copy = t
        copy.done.toggle()
        withAnimation(.snappy) { store.upsert(copy) }
    }

    var body: some View {
        NavigationStack {
            List {
                if store.tecTlajo == nil {
                    Section {
                        Button { connecting = true } label: {
                            Label {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Conecta TecTlajo").fontWeight(.semibold).foregroundStyle(Theme.ink)
                                    Text("Ve aquí las tareas de la plataforma y recibe un aviso cuando suban una nueva.")
                                        .font(.caption).foregroundStyle(Theme.inkSoft)
                                }
                            } icon: {
                                Image(systemName: "graduationcap.fill").foregroundStyle(Theme.primary)
                            }
                        }
                    }
                    .listRowBackground(Theme.card)
                } else if let e = store.tecError {
                    Section {
                        Label(e, systemImage: "exclamationmark.triangle").font(.caption).foregroundStyle(Theme.warn)
                    }
                    .listRowBackground(Theme.card)
                }
                let groups = Dictionary(grouping: visible, by: Bucket.of)
                let counts = pendingCounts(groups)
                // Si el grupo elegido se queda vacío (ya no hay atrasadas), se vuelve a ver todo.
                let active = scope.flatMap { (counts[$0] ?? 0) > 0 ? $0 : nil }
                if !counts.isEmpty {
                    Section {
                        TaskSummary(counts: counts, selection: active) { s in withAnimation(.snappy) { scope = s } }
                            .listRowInsets(EdgeInsets())
                            .listRowBackground(Color.clear)
                    }
                }
                ForEach(Bucket.allCases, id: \.self) { b in
                    if let items = groups[b], active == nil || b.scope == active {
                        Section {
                            // Las hechas van plegadas: con TecTlajo se juntan muchas entregadas.
                            ForEach(b == .done && !showDone ? [] : items) { t in
                                TaskRow(task: t, subject: store.subject(t.subjectID)) { toggle(t) }
                                    .listRowBackground(Theme.card)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        if t.assignID != nil { opened = t }
                                        else if let link = t.link.flatMap(URL.init(string:)) { openURL(link) }
                                        else if t.school != true { editing = t }
                                    }
                                    .swipeActions(edge: .leading) {
                                        // Las de TecTlajo se marcan solas al entregarlas.
                                        if t.assignID == nil {
                                            Button(t.done ? "Pendiente" : "Hecha", systemImage: t.done ? "arrow.uturn.backward" : "checkmark") {
                                                toggle(t)
                                            }
                                            .tint(t.done ? Theme.warn : Theme.primary)
                                        }
                                    }
                                    .swipeActions(edge: .trailing) {
                                        // Las del maestro y las de TecTlajo volverían a aparecer al sincronizar.
                                        if t.school != true && t.link == nil {
                                            Button("Borrar", systemImage: "trash", role: .destructive) {
                                                withAnimation { store.tasks.removeAll { $0.id == t.id } }
                                            }
                                        }
                                    }
                            }
                        } header: {
                            if b == .done {
                                Button { withAnimation(.snappy) { showDone.toggle() } } label: {
                                    HStack {
                                        Text("\(b.title) (\(items.count))")
                                        Spacer()
                                        Image(systemName: "chevron.down").rotationEffect(.degrees(showDone ? 0 : -90))
                                    }
                                    .foregroundStyle(Theme.inkSoft)
                                }
                                .accessibilityLabel(showDone ? "Ocultar hechas" : "Mostrar hechas")
                            } else {
                                BucketHeader(bucket: b, count: items.count)
                            }
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .refreshable { try? await store.syncTecTlajo() }
            .navigationDestination(item: $opened) { AssignmentView(task: $0) }
            .sheet(isPresented: $connecting) { TecTlajoConnect() }
            .sensoryFeedback(.selection, trigger: scope)
            .sensoryFeedback(trigger: store.tasks.filter(\.done).count) { old, new in
                new > old ? .success : .impact(weight: .light)
            }
            .overlay {
                // Sin TecTlajo conectado, la lista ya muestra la tarjeta para conectarlo.
                if visible.isEmpty && store.tecTlajo != nil {
                    ContentUnavailableView {
                        Label("Todo al día", systemImage: "checkmark.circle")
                    } description: {
                        Text("Aquí aparecen tus tareas y las que deje tu maestro.")
                    } actions: {
                        Button("Agregar tarea") { editing = TaskItem(subjectID: filter) }.buttonStyle(.borderedProminent)
                    }
                }
            }
            .navigationTitle("Tareas")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Menu {
                        Picker("Materia", selection: $filter) {
                            Text("Todas").tag(UUID?.none)
                            ForEach(store.all) { Text($0.name).tag(Optional($0.id)) }
                        }
                        if let t = store.tecTlajo {
                            Section("TecTlajo · \(t.user)") {
                                Button("Actualizar tareas", systemImage: "arrow.clockwise") { Task { try? await store.syncTecTlajo() } }
                                Button("Desconectar TecTlajo", systemImage: "xmark.circle", role: .destructive) { store.disconnectTecTlajo() }
                            }
                        } else {
                            Button("Conectar TecTlajo", systemImage: "graduationcap") { connecting = true }
                        }
                    } label: {
                        Label("Filtrar", systemImage: filter == nil
                              ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Agregar", systemImage: "plus") { editing = TaskItem(subjectID: filter) }
                }
            }
            .sheet(item: $editing) { t in
                TaskForm(draft: t) { store.upsert($0) }
            }
            .onChange(of: store.newTask, initial: true) {
                if store.newTask {
                    editing = TaskItem(subjectID: filter)
                    store.newTask = false
                }
            }
        }
    }
}

/// Grupos de la lista de tareas, en el orden en que se muestran.
enum Bucket: Int, CaseIterable {
    case overdue, today, tomorrow, week, later, done

    var title: String {
        ["Atrasadas", "Hoy", "Mañana", "Esta semana", "Más adelante", "Hechas"][rawValue]
    }

    /// A cuál de los tres grupos grandes del resumen pertenece (las hechas, a ninguno).
    var scope: TaskScope? {
        switch self {
        case .overdue: .overdue
        case .today, .tomorrow, .week: .current
        case .later: .future
        case .done: nil
        }
    }

    static func of(_ t: TaskItem) -> Bucket {
        let cal = Calendar.current
        if t.done { return .done }
        if t.due < .now { return .overdue }
        if cal.isDateInToday(t.due) { return .today }
        if cal.isDateInTomorrow(t.due) { return .tomorrow }
        if t.due < cal.date(byAdding: .day, value: 7, to: cal.startOfDay(for: .now))! { return .week }
        return .later
    }
}

/// Los tres grupos grandes del resumen: lo atrasado, lo de estos días y lo que viene después.
enum TaskScope: CaseIterable {
    case overdue, current, future

    var title: String {
        switch self {
        case .overdue: "Atrasadas"
        case .current: "Esta semana"
        case .future: "Más adelante"
        }
    }
    var icon: String {
        switch self {
        case .overdue: "exclamationmark.circle.fill"
        case .current: "clock.fill"
        case .future: "calendar"
        }
    }
    var color: Color {
        switch self {
        case .overdue: Theme.danger
        case .current: Theme.warn
        case .future: Theme.primary
        }
    }
}

/// Resumen de pendientes arriba de la lista. Tocar uno deja solo ese grupo; tocarlo otra vez vuelve a mostrar todo.
struct TaskSummary: View {
    let counts: [TaskScope: Int]
    let selection: TaskScope?
    let onSelect: (TaskScope?) -> Void

    var body: some View {
        HStack(spacing: 8) {
            ForEach(TaskScope.allCases, id: \.self) { s in
                let n = counts[s] ?? 0
                let on = selection == s
                Button { onSelect(on ? nil : s) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Image(systemName: s.icon).font(.footnote.weight(.semibold)).foregroundStyle(n == 0 ? Theme.inkSoft : s.color)
                            Text("\(n)").font(.title3.bold()).foregroundStyle(n == 0 ? Theme.inkSoft : Theme.ink)
                                .contentTransition(.numericText())
                        }
                        Text(s.title).font(.caption.weight(.medium)).foregroundStyle(Theme.inkSoft)
                            .lineLimit(1).minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .background(on ? s.color.opacity(0.16) : Theme.card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay {
                        if on { RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(s.color, lineWidth: 1.5) }
                    }
                }
                .buttonStyle(.plain)
                .disabled(n == 0 && !on)
                .accessibilityLabel("\(s.title): \(n)")
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
    }
}

/// Encabezado de cada grupo de la lista: ícono (solo lo urgente), nombre y cuántas tareas tiene.
struct BucketHeader: View {
    let bucket: Bucket
    let count: Int

    var body: some View {
        let color = bucket == .overdue ? Theme.danger : bucket == .today ? Theme.warn : Theme.inkSoft
        HStack(spacing: 6) {
            if bucket == .overdue { Image(systemName: "exclamationmark.circle.fill") }
            if bucket == .today { Image(systemName: "clock.fill") }
            Text(bucket.title)
            Text("\(count)").font(.caption2.weight(.bold))
                .padding(.horizontal, 7).padding(.vertical, 2)
                .background(color.opacity(0.14), in: Capsule())
        }
        .foregroundStyle(color)
    }
}

struct TaskRow: View {
    let task: TaskItem
    let subject: Subject?
    let toggle: () -> Void

    /// "Hoy 23:59", "Mañana 8:00", "viernes 23:59" o "12 nov 23:59".
    static func dueText(_ d: Date) -> String {
        let cal = Calendar.current
        let hour = clockText(d)
        if cal.isDateInToday(d) { return "Hoy \(hour)" }
        if cal.isDateInTomorrow(d) { return "Mañana \(hour)" }
        if abs(d.timeIntervalSinceNow) < 6 * 86400 { return "\(d.formatted(.dateTime.weekday(.wide))) \(hour)" }
        return "\(d.formatted(.dateTime.day().month(.abbreviated))) \(hour)"
    }

    /// Para la lista: las atrasadas dicen hace cuánto vencieron ("Venció hace 2 días") y las que están por
    /// vencer, cuánto falta ("Hoy 23:59 · faltan 5 h"). Las demás, su fecha de siempre.
    static func statusText(_ t: TaskItem, now: Date = .now) -> String {
        if t.done { return dueText(t.due) }
        let diff = t.due.timeIntervalSince(now)
        let min = Int(abs(diff) / 60)
        if diff < 0 {
            if min < 60 { return "Venció hace \(max(min, 1)) min" }
            if min < 24 * 60 { return "Venció hace \(min / 60) h" }
            if min < 7 * 24 * 60 { let d = min / 1440; return "Venció hace \(d) día\(d == 1 ? "" : "s")" }
            return "Venció el \(t.due.formatted(.dateTime.day().month(.abbreviated)))"
        }
        if min < 60 { return "\(dueText(t.due)) · faltan \(max(min, 1)) min" }
        if min < 12 * 60 { return "\(dueText(t.due)) · faltan \(min / 60) h" }
        return dueText(t.due)
    }

    var body: some View {
        // Las de TecTlajo no tienen materia propia: el color sale del curso para que cada curso se distinga.
        let color = subject.map { subjectColor($0.color) } ?? task.courseID.map(subjectColor) ?? Theme.inkSoft
        let fromPlatform = task.assignID != nil
        let late = !task.done && task.due < .now
        let soon = !task.done && !late && task.due < .now + 2 * 86400

        HStack(alignment: .top, spacing: 12) {
            // Las de TecTlajo se marcan solas al entregarlas en la plataforma.
            Button(action: toggle) {
                Image(systemName: task.done ? "checkmark.circle.fill" : "circle")
                    .font(.title2)
                    .foregroundStyle(task.done ? Theme.primary : color)
                    .contentTransition(.symbolEffect(.replace))
            }
            .buttonStyle(.plain)
            .frame(width: 36, height: 36)
            .contentShape(Rectangle())
            .disabled(fromPlatform)
            .accessibilityLabel(task.done ? "Marcar como pendiente" : "Marcar como hecha")

            VStack(alignment: .leading, spacing: 6) {
                Text(task.title)
                    .font(.body.weight(.semibold))
                    .lineLimit(3)
                    .strikethrough(task.done && !fromPlatform)
                    .foregroundStyle(task.done ? Theme.inkSoft : Theme.ink)
                if let name = subject?.name ?? task.course {
                    HStack(spacing: 6) {
                        Circle().fill(color).frame(width: 8, height: 8)
                        Text(name).font(.subheadline).foregroundStyle(Theme.inkSoft).lineLimit(1)
                        if fromPlatform {
                            Image(systemName: "graduationcap.fill").font(.caption2).foregroundStyle(Theme.inkSoft)
                                .accessibilityLabel("De TecTlajo")
                        }
                        if task.school == true {
                            Image(systemName: "person.fill").font(.caption2).foregroundStyle(Theme.inkSoft)
                                .accessibilityLabel("La dejó el maestro")
                        }
                    }
                }
                HStack(spacing: 6) {
                    Label(Self.statusText(task), systemImage: late ? "exclamationmark.circle.fill" : "clock")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(late ? Theme.danger : soon ? Theme.onPencil : Theme.inkSoft)
                        .padding(.horizontal, 8).padding(.vertical, 4)
                        .background(late ? Theme.danger.opacity(0.14) : soon ? Theme.pencil.opacity(0.55) : Theme.raised, in: Capsule())
                    if fromPlatform && task.done {
                        Label("Entregada", systemImage: "checkmark")
                            .font(.caption.weight(.semibold)).foregroundStyle(Theme.primary)
                            .padding(.horizontal, 8).padding(.vertical, 4)
                            .background(Theme.primary.opacity(0.12), in: Capsule())
                    }
                    if task.notify && !task.done {
                        Image(systemName: "bell.fill").font(.caption2).foregroundStyle(Theme.inkSoft).accessibilityLabel("Con recordatorio")
                    }
                }
            }
            Spacer(minLength: 0)
            if fromPlatform {
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(Theme.inkSoft).padding(.top, 8)
            }
        }
        .padding(.vertical, 6)
    }
}

struct TaskForm: View {
    @EnvironmentObject var store: Store
    @State var draft: TaskItem
    var onSave: (TaskItem) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("¿Qué hay que hacer?", text: $draft.title, axis: .vertical)
                    Picker("Materia", selection: $draft.subjectID) {
                        Text("Ninguna").tag(UUID?.none)
                        ForEach(store.all) { Text($0.name).tag(Optional($0.id)) }
                    }
                }
                .listRowBackground(Theme.card)
                Section {
                    DatePicker("Entrega", selection: $draft.due)
                    Toggle("Avisarme", isOn: $draft.notify)
                }
                .listRowBackground(Theme.card)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Tarea")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") { onSave(draft); dismiss() }
                        .fontWeight(.semibold)
                        .disabled(draft.title.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
