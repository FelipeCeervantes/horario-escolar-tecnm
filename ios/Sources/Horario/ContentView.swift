import HorarioShared
import SwiftUI

let brand = Theme.primary               // color principal de la app
let weekOrder = [2, 3, 4, 5, 6, 7, 1]   // lunes primero
private let dayLetters = [2: "L", 3: "M", 4: "X", 5: "J", 6: "V", 7: "S", 1: "D"]

func dayName(_ d: Int) -> String { Calendar.current.weekdaySymbols[d - 1].capitalized }
func shortDay(_ d: Int) -> String { Calendar.current.shortWeekdaySymbols[d - 1].capitalized }
func timeRange(_ s: Date, _ e: Date) -> String { "\(clockText(s))–\(clockText(e))" }

/// Fecha de ese día de la semana dentro de la semana actual (de lunes a domingo).
func dateInWeek(_ weekday: Int) -> Date {
    let cal = Calendar.current
    let today = cal.startOfDay(for: .now)
    let offset = weekOrder.firstIndex(of: weekday)! - weekOrder.firstIndex(of: cal.component(.weekday, from: today))!
    return cal.date(byAdding: .day, value: offset, to: today)!
}

/// Según la sesión: login, vista de maestro o vista de alumno.
struct ContentView: View {
    @EnvironmentObject var store: Store

    var body: some View {
        Group {
            if store.session == nil {
                LoginView()
            } else if store.isTeacher {
                TeacherView()
            } else {
                StudentView()
            }
        }
        .animation(.snappy, value: store.session == nil)
        .alert(store.alert ?? "", isPresented: Binding(get: { store.alert != nil }, set: { if !$0 { store.alert = nil } })) {
            Button("OK") {}
        }
        .overlay(alignment: .top) {
            if let t = store.toast {
                Toast(text: t)
                    .onTapGesture { withAnimation { store.toast = nil } }
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .sheet(item: $store.scanResult) { r in
            ScanResultView(result: r).presentationDetents([.height(360)])
        }
    }
}

struct StudentView: View {
    @EnvironmentObject var store: Store

    var body: some View {
        TabView(selection: $store.tab) {
            ScheduleView()
                .tabItem { Label("Horario", systemImage: "calendar") }
                .tag(0)
            SubjectsView()
                .tabItem { Label("Materias", systemImage: "books.vertical") }
                .tag(1)
            TasksView()
                .tabItem { Label("Tareas", systemImage: "checklist") }
                // Pendientes atrasadas o que vencen en las próximas 48 horas.
                .badge(store.tasks.filter { !$0.done && $0.due < .now + 2 * 86400 }.count)
                .tag(2)
        }
    }
}

// MARK: - Horario (un día a la vez, como línea de tiempo)

struct ClassEntry: Identifiable {
    let subject: Subject
    let slot: Slot
    var moved = false           // ese día se da en otro horario (adelanto o intercambio)
    var id: UUID { slot.id }
    var color: Color { subjectColor(subject.color) }
    var room: String { slot.room ?? subject.room }
}

enum ClassState { case past, now, future }

func durationText(_ m: Int) -> String {
    m >= 60 ? (m % 60 == 0 ? "\(m / 60) h" : "\(m / 60) h \(m % 60) min") : "\(m) min"
}

struct ScheduleView: View {
    @EnvironmentObject var store: Store
    @State private var editing: Subject?
    @State private var joining = false
    @State private var scanning = false
    @State private var quick: QuickNotice?
    @State private var noticeFor: [UUID]?
    @State private var changing = false
    @State private var groupPost: Bool?          // formulario del jefe de grupo: false = aviso, true = votación
    @State private var day = Calendar.current.component(.weekday, from: .now)

    private var today: Int { Calendar.current.component(.weekday, from: .now) }

    /// Las clases de ese día de esta semana, con los cambios de horario de ese día aplicados.
    private func entries(on day: Int) -> [ClassEntry] {
        let date = dayString(dateInWeek(day))
        let normal = store.all
            .flatMap { s in s.slots.filter { $0.weekday == day }.map { ClassEntry(subject: s, slot: $0) } }
            .filter { e in !store.changes.contains { $0.bloque_id == e.slot.id && $0.fecha == date } }
        let moved = store.changes.filter { $0.nueva_fecha == date }.compactMap { k -> ClassEntry? in
            guard let s = store.subject(ofSlot: k.bloque_id), let slot = s.slots.first(where: { $0.id == k.bloque_id }) else { return nil }
            return ClassEntry(subject: s, slot: Slot(id: slot.id, weekday: day, start: clock(k.inicio), end: clock(k.fin),
                                                     room: k.aula?.nombre ?? slot.room), moved: true)
        }
        return (normal + moved).sorted { minutes($0.slot.start) < minutes($1.slot.start) }
    }

    /// La clase que está en curso, o la siguiente de hoy.
    private var currentOrNext: ClassEntry? {
        let now = minutes(.now)
        let items = entries(on: today)
        return items.first { minutes($0.slot.start) <= now && now < minutes($0.slot.end) }
            ?? items.first { minutes($0.slot.start) > now }
    }

    private var greeting: String {
        guard let name = store.session?.profile?.nombre.split(separator: " ").first else { return "Horario" }
        return "Hola, \(name)"
    }

    private var dayHeading: String {
        day == today ? "Hoy" : "\(dayName(day)) \(Calendar.current.component(.day, from: dateInWeek(day)))"
    }

    private func state(_ e: ClassEntry, _ nowMin: Int) -> ClassState {
        guard day == today else { return .future }
        if minutes(e.slot.end) <= nowMin { return .past }
        return minutes(e.slot.start) <= nowMin ? .now : .future
    }

    var body: some View {
        NavigationStack {
            GeometryReader { screen in
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    Text(Date.now.formatted(.dateTime.weekday(.wide).day().month(.wide)).capitalized)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(Theme.inkSoft)
                        .padding(.top, -8)

                    if store.syncError != nil {
                        Label("Sin conexión: ves lo último que se guardó", systemImage: "wifi.slash")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(Theme.inkSoft)
                    }

                    if !store.notices.isEmpty || !store.groupPosts.isEmpty {
                        VStack(spacing: 10) {
                            ForEach(store.notices) { n in
                                NoticeCard(notice: n, subject: store.subject(n.clase_id))
                                    .transition(.move(edge: .top).combined(with: .opacity))
                            }
                            ForEach(store.groupPosts) { p in
                                GroupPostCard(post: p).transition(.move(edge: .top).combined(with: .opacity))
                            }
                        }
                    }

                    WeekStrip(selection: $day, today: today) { !entries(on: $0).isEmpty }

                    let items = entries(on: day)
                    TimelineView(.periodic(from: .now, by: 30)) { ctx in
                        let nowMin = minutes(ctx.date)
                        VStack(alignment: .leading, spacing: 16) {
                            if day == today && !items.isEmpty {
                                NowCard(now: ctx.date, entries: items,
                                        onScan: { scanning = true },
                                        onNotice: store.isTeacher ? { noticeFor = currentOrNext.map { [$0.subject.id] } ?? [] } : nil)
                            }
                            if !items.isEmpty {
                                Text("\(dayHeading) · \(items.count) clase\(items.count == 1 ? "" : "s")")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Theme.inkSoft)
                                VStack(spacing: 0) {
                                    ForEach(Array(items.enumerated()), id: \.element.id) { i, e in
                                        TimelineRow(entry: e, state: state(e, nowMin), isFirst: i == 0, isLast: i == items.count - 1,
                                                    cancelled: store.cancellation(of: e.subject.id, on: dateInWeek(day)) != nil)
                                            // Crece para cubrir lo que sobra de pantalla, con tope para que 1 o 2 clases no queden enormes.
                                            .frame(maxHeight: 160)
                                            .onTapGesture { if !store.isSchool(e.subject) { editing = e.subject } }
                                    }
                                }
                            }
                        }
                    }

                    if items.isEmpty && !store.all.isEmpty {
                        VStack(spacing: 10) {
                            Image(systemName: "sun.max.fill")
                                .font(.system(size: 40))
                                .foregroundStyle(Theme.pencil)
                                .symbolEffect(.bounce, value: day)
                            Text("Día libre").font(.title3.bold()).foregroundStyle(Theme.ink)
                            Text("No tienes clases el \(dayName(day).lowercased()).")
                                .font(.subheadline).foregroundStyle(Theme.inkSoft)
                        }
                        // Centrado en lo que queda de pantalla bajo los días.
                        .frame(maxWidth: .infinity, minHeight: 200, maxHeight: .infinity)
                    }
                }
                // Al menos el alto de la pantalla: el espacio que sobra se reparte entre las clases (o centra "Día libre").
                .frame(minHeight: screen.size.height - 24, alignment: .top)
                .padding(.horizontal, 20)
                .padding(.bottom, 24)
                .animation(.snappy, value: day)
            }
            }
            .refreshable { await store.sync() }
            .background(Theme.paper)
            .overlay {
                if store.all.isEmpty {
                    if store.isTeacher {
                        ContentUnavailableView("Sin clases asignadas", systemImage: "calendar",
                                               description: Text("Cuando el administrador te asigne grupos, aparecerán aquí."))
                    } else {
                        ContentUnavailableView {
                            Label("Arma tu horario", systemImage: "calendar.badge.plus")
                        } description: {
                            Text("Carga las clases de tu grupo con el código que te da la escuela, o agrega tus propias materias.")
                        } actions: {
                            Button("Cargar con código") { joining = true }
                                .buttonStyle(.borderedProminent)
                                .controlSize(.large)
                            Button("Agregar materia propia") { editing = Subject(color: 0) }
                        }
                    }
                }
            }
            .navigationTitle(greeting)
            .toolbar {
                if store.isTeacher {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu {
                            Button("No habrá clase", systemImage: "xmark.circle") { quick = QuickNotice(tipo: "sin_clase") }
                            Menu("Llego tarde", systemImage: "clock.badge.exclamationmark") {
                                ForEach([10, 20, 30], id: \.self) { m in
                                    Button("\(m) min") { quick = QuickNotice(tipo: "tarde", minutes: m) }
                                }
                            }
                            Menu("Receso", systemImage: "cup.and.saucer") {
                                ForEach([15, 20, 30], id: \.self) { m in
                                    Button("\(m) min") { quick = QuickNotice(tipo: "receso", minutes: m) }
                                }
                            }
                            Divider()
                            Button("Otro aviso…", systemImage: "square.and.pencil") {
                                noticeFor = currentOrNext.map { [$0.subject.id] } ?? []
                            }
                            Button("Cambios de clase…", systemImage: "arrow.left.arrow.right") { changing = true }
                        } label: {
                            Label("Avisar", systemImage: "megaphone")
                        }
                    }
                } else {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu {
                            Button("Cargar con código", systemImage: "number") { joining = true }
                            Button("Materia propia", systemImage: "plus") { editing = Subject(color: store.all.count) }
                            if !store.leaderGroups.isEmpty {
                                Section("Jefe de grupo") {
                                    Button("Avisar a mi grupo…", systemImage: "megaphone") { groupPost = false }
                                    Button("Nueva votación…", systemImage: "chart.bar") { groupPost = true }
                                }
                            }
                        } label: {
                            Label("Agregar", systemImage: "plus")
                        }
                    }
                }
            }
            .sheet(item: Binding(get: { groupPost.map { PollFlag(poll: $0) } }, set: { groupPost = $0?.poll })) {
                GroupPostForm(poll: $0.poll)
            }
            .sheet(item: $editing) { s in
                SubjectForm(draft: s) { store.upsert($0) }
            }
            .sheet(isPresented: $joining) { JoinView() }
            .sheet(isPresented: $changing) { ClassChangesView() }
            .fullScreenCover(isPresented: $scanning) { ScanView() }
            .sheet(item: Binding(get: { noticeFor.map(IDList.init) }, set: { noticeFor = $0?.ids })) {
                NoticeForm(targets: Set($0.ids))
            }
            .confirmationDialog(quickTitle, isPresented: Binding(get: { quick != nil }, set: { if !$0 { quick = nil } }),
                                titleVisibility: .visible) {
                if let q = quick, let e = currentOrNext {
                    Button("Enviar a \(e.subject.name)" + (e.subject.group.map { " · \($0)" } ?? "")) {
                        Task {
                            do {
                                try await store.sendNotice(tipo: q.tipo, to: [e.subject.id], date: .now, minutes: q.minutes, room: nil, text: "")
                                store.alert = "Aviso enviado"
                            } catch {
                                store.alert = error.localizedDescription
                            }
                        }
                    }
                }
            } message: {
                if currentOrNext == nil { Text("Ya no tienes clases hoy. Usa «Otro aviso…» para elegir día y grupo.") }
            }
        }
    }

    private var quickTitle: String {
        guard let q = quick else { return "" }
        return Notice(id: UUID(), clase_id: UUID(), tipo: q.tipo, fecha: "", minutos: q.minutes, texto: nil, aula: nil).text
    }
}

/// Para abrir el formulario del jefe como aviso (false) o votación (true).
struct PollFlag: Identifiable { let poll: Bool; var id: Bool { poll } }

struct QuickNotice {
    var tipo: String
    var minutes: Int?
}

/// Para abrir una hoja con una lista de clases.
struct IDList: Identifiable {
    var ids: [UUID]
    var id: String { ids.map(\.uuidString).joined() }
}

struct NoticeCard: View {
    let notice: Notice
    let subject: Subject?

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: notice.icon)
                .font(.body.weight(.semibold))
                .foregroundStyle(notice.color)
                .frame(width: 38, height: 38)
                .background(notice.color.opacity(0.15), in: Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(subject.map { $0.name + ($0.group.map { " · \($0)" } ?? "") } ?? "Aviso")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.inkSoft)
                Text(notice.text)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Theme.ink)
                if notice.fecha != dayString(.now), let d = parseDay(notice.fecha) {
                    Text(d.formatted(.dateTime.weekday(.wide).day().month()).capitalized)
                        .font(.caption)
                        .foregroundStyle(Theme.inkSoft)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(notice.color.opacity(0.3), lineWidth: 1)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Lunes a domingo de esta semana, con su fecha. El seleccionado se desliza entre días.
struct WeekStrip: View {
    @Binding var selection: Int
    let today: Int
    let hasClasses: (Int) -> Bool
    @Namespace private var pill

    var body: some View {
        HStack(spacing: 6) {
            ForEach(weekOrder, id: \.self) { d in
                let selected = d == selection
                let number = Calendar.current.component(.day, from: dateInWeek(d))
                Button {
                    withAnimation(.snappy(duration: 0.3)) { selection = d }
                } label: {
                    VStack(spacing: 3) {
                        Text(dayLetters[d]!)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(selected ? Theme.onPrimary.opacity(0.85) : Theme.inkSoft)
                        Text("\(number)")
                            .font(.headline.monospacedDigit())
                            .foregroundStyle(selected ? Theme.onPrimary : (d == today ? Theme.primary : Theme.ink))
                        Circle()
                            .fill(hasClasses(d) ? (selected ? Theme.onPrimary : Theme.primary) : Color.clear)
                            .frame(width: 5, height: 5)
                    }
                    .frame(maxWidth: .infinity, minHeight: 64)
                    .background {
                        if selected {
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .fill(Theme.primary)
                                .matchedGeometryEffect(id: "dia", in: pill)
                        } else {
                            RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.card)
                        }
                    }
                    .overlay {
                        if d == today && !selected {
                            RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.primary.opacity(0.45), lineWidth: 1.5)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(dayName(d)) \(number)" + (d == today ? ", hoy" : "") + (hasClasses(d) ? ", con clases" : ""))
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
        .sensoryFeedback(.selection, trigger: selection)
    }
}

/// Tarjeta principal del día: la clase de ahora con su avance, o la siguiente.
struct NowCard: View {
    @EnvironmentObject var store: Store
    @State private var showList: ClassEntry?
    let now: Date
    let entries: [ClassEntry]
    var onScan: (() -> Void)?
    var onNotice: (() -> Void)?

    var body: some View {
        let nowMin = minutes(now)
        let current = entries.first { minutes($0.slot.start) <= nowMin && nowMin < minutes($0.slot.end) }
        let next = entries.first { minutes($0.slot.start) > nowMin }

        if let e = current ?? next, let cancelled = store.cancellation(of: e.subject.id, on: now) {
            // Tiempo libre: desde ahora (o desde que empezaba) hasta la siguiente clase que sí hay.
            let from = max(nowMin, minutes(e.slot.start))
            let nextReal = entries.first {
                minutes($0.slot.start) >= minutes(e.slot.end) && store.cancellation(of: $0.subject.id, on: now) == nil
            }
            CancelledCard(entry: e, notice: cancelled, from: from, until: nextReal.map { minutes($0.slot.start) })
        } else if let e = current ?? next {
            let arrived = store.arrivals[e.slot.id]
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text(current != nil ? "AHORA" : "SIGUIENTE")
                        .font(.caption.weight(.bold))
                        .tracking(0.8)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(current != nil ? Theme.pencil : Theme.raised, in: Capsule())
                        .foregroundStyle(current != nil ? Theme.onPencil : Theme.inkSoft)
                    Spacer()
                    if let c = current {
                        Text("\(percent(c, nowMin))%")
                            .font(.title2.bold().monospacedDigit())
                            .foregroundStyle(Theme.ink)
                            .contentTransition(.numericText())
                    }
                }

                VStack(alignment: .leading, spacing: 4) {
                    Text(e.subject.name)
                        .font(.title2.bold())
                        .foregroundStyle(Theme.ink)
                    HStack(spacing: 12) {
                        if !e.room.isEmpty { Label(e.room, systemImage: "mappin.and.ellipse") }
                        if store.isTeacher, let g = e.subject.group { Label(g, systemImage: "person.3") }
                    }
                    .font(.subheadline)
                    .foregroundStyle(Theme.inkSoft)
                    .lineLimit(1)
                }

                if let c = current {
                    let value = Double(percent(c, nowMin)) / 100
                    GeometryReader { g in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Theme.line)
                            Capsule().fill(c.color).frame(width: max(8, g.size.width * value))
                        }
                    }
                    .frame(height: 8)
                    .animation(.smooth(duration: 0.6), value: value)
                    .accessibilityElement()
                    .accessibilityLabel("Avance de la clase")
                    .accessibilityValue("\(percent(c, nowMin)) por ciento")
                    Text("Faltan \(durationText(minutes(c.slot.end) - nowMin))")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Theme.inkSoft)
                } else {
                    Text("Empieza a las \(clockText(e.slot.start)) · en \(durationText(minutes(e.slot.start) - nowMin))")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(Theme.inkSoft)
                }

                if let arrived {
                    Label(store.isTeacher ? "Entrada registrada · \(clockText(arrived))" : "El maestro ya llegó · \(clockText(arrived))",
                          systemImage: "checkmark.circle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.primary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Theme.primary.opacity(0.12), in: Capsule())
                        .transition(.scale(scale: 0.8).combined(with: .opacity))
                }

                // Alumno: en cuanto el maestro registra su llegada, puede marcar su asistencia con el mismo QR del aula.
                if !store.isTeacher, arrived != nil, let onScan {
                    if let mine = store.myMarks[e.slot.id] {
                        Label("Tu asistencia · \(clockText(mine))", systemImage: "person.fill.checkmark")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.primary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(Theme.primary.opacity(0.12), in: Capsule())
                            .transition(.scale(scale: 0.8).combined(with: .opacity))
                    } else {
                        Button(action: onScan) {
                            Label("Marcar mi asistencia", systemImage: "qrcode.viewfinder")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                        .transition(.scale(scale: 0.9).combined(with: .opacity))
                    }
                }

                if store.isTeacher, let onScan, let onNotice {
                    HStack(spacing: 10) {
                        // Ya registró su entrada: el botón desaparece y en su lugar queda la lista de asistencia.
                        if arrived == nil {
                            Button(action: onScan) {
                                Label("Registrar entrada", systemImage: "qrcode.viewfinder")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.borderedProminent)
                        } else {
                            Button { showList = e } label: {
                                Label("Lista", systemImage: "person.3")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        Button(action: onNotice) {
                            Label("Avisar", systemImage: "megaphone")
                        }
                        .buttonStyle(.bordered)
                    }
                    .controlSize(.large)
                    .padding(.top, 2)
                }
            }
            .padding(18)
            .background {
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .fill(Theme.card)
                    .overlay {
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .fill(LinearGradient(colors: [e.color.opacity(0.18), e.color.opacity(0.02)], startPoint: .top, endPoint: .bottom))
                    }
            }
            .overlay {
                RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(e.color.opacity(0.25), lineWidth: 1)
            }
            .animation(.snappy, value: arrived)
            .animation(.snappy, value: store.myMarks[e.slot.id])
            .sheet(item: $showList) { AttendanceSheet(entry: $0) }
        } else {
            let pending = store.tasks.filter { !$0.done }.count
            HStack(spacing: 14) {
                Image(systemName: "checkmark.seal.fill")
                    .font(.largeTitle)
                    .foregroundStyle(Theme.primary)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Terminaste por hoy").font(.headline).foregroundStyle(Theme.ink)
                    Text(pending == 0 ? "No tienes tareas pendientes" : "Te quedan \(pending) tarea\(pending == 1 ? "" : "s") pendiente\(pending == 1 ? "" : "s")")
                        .font(.subheadline)
                        .foregroundStyle(Theme.inkSoft)
                }
                Spacer(minLength: 0)
            }
            .padding(18)
            .background(Theme.card, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
    }

    private func percent(_ c: ClassEntry, _ nowMin: Int) -> Int {
        let total = max(minutes(c.slot.end) - minutes(c.slot.start), 1)
        return min(100, max(0, (nowMin - minutes(c.slot.start)) * 100 / total))
    }
}

/// La clase de ahora (o la siguiente) se canceló: se dice claro y se muestra el tiempo libre.
struct CancelledCard: View {
    let entry: ClassEntry
    let notice: Notice
    let from: Int
    let until: Int?
    @State private var appear = false

    private func hm(_ m: Int) -> String { String(format: "%d:%02d", m / 60, m % 60) }

    var body: some View {
        let free = (until ?? from) - from
        VStack(alignment: .leading, spacing: 14) {
            Text("CLASE CANCELADA")
                .font(.caption.weight(.bold))
                .tracking(0.8)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(Theme.danger.opacity(0.15), in: Capsule())
                .foregroundStyle(Theme.danger)

            VStack(alignment: .leading, spacing: 4) {
                Text(entry.subject.name)
                    .font(.title2.bold())
                    .foregroundStyle(Theme.ink)
                    .strikethrough(color: Theme.inkSoft)
                Text(notice.texto ?? "Tu maestro avisó que hoy no habrá clase.")
                    .font(.subheadline)
                    .foregroundStyle(Theme.inkSoft)
            }

            HStack(spacing: 14) {
                Image(systemName: until == nil ? "sun.max.fill" : "cup.and.saucer.fill")
                    .font(.system(size: 28))
                    .foregroundStyle(Theme.pencil)
                    .frame(width: 56, height: 56)
                    .background(Theme.pencil.opacity(0.18), in: Circle())
                    .symbolEffect(.bounce, options: .repeat(2), value: appear)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    if let until {
                        Text("Tienes \(durationText(free)) libre\(free == 60 ? "" : "s")")
                            .font(.headline)
                            .foregroundStyle(Theme.ink)
                        Text("De \(hm(from)) a \(hm(until))")
                            .font(.subheadline)
                            .foregroundStyle(Theme.inkSoft)
                    } else {
                        Text("Tienes el resto del día libre").font(.headline).foregroundStyle(Theme.ink)
                        Text("Ya no hay más clases hoy").font(.subheadline).foregroundStyle(Theme.inkSoft)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .background(Theme.raised.opacity(0.7), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .padding(18)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Theme.danger.opacity(0.3), lineWidth: 1)
        }
        .onAppear { appear.toggle() }
        .accessibilityElement(children: .combine)
    }
}

/// Microaviso que baja desde arriba y se va solo.
struct Toast: View {
    let text: String

    var body: some View {
        Label(text, systemImage: "checkmark.circle.fill")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Theme.ink)
            .symbolRenderingMode(.multicolor)
            .padding(.horizontal, 18)
            .padding(.vertical, 12)
            .background(Theme.card, in: Capsule())
            .overlay { Capsule().strokeBorder(Theme.primary.opacity(0.35), lineWidth: 1) }
            .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
            .padding(.top, 8)
            .padding(.horizontal, 20)
            .accessibilityAddTraits(.isStaticText)
    }
}

/// Lo que ve el maestro al escanear: palomita grande o el motivo por el que no se pudo.
struct ScanResultView: View {
    let result: ScanResult
    @Environment(\.dismiss) private var dismiss
    @State private var shown = false

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: result.ok ? "checkmark.circle.fill" : "xmark.circle.fill")
                .font(.system(size: 80))
                .foregroundStyle(result.ok ? Theme.primary : Theme.danger)
                .scaleEffect(shown ? 1 : 0.3)
                .opacity(shown ? 1 : 0)
                .symbolEffect(.bounce, value: shown)
                .padding(.top, 8)
            Text(result.title)
                .font(.title2.bold())
                .foregroundStyle(Theme.ink)
            Text(result.detail)
                .font(.body)
                .multilineTextAlignment(.center)
                .foregroundStyle(Theme.inkSoft)
            Spacer(minLength: 0)
            Button { dismiss() } label: {
                Text("Listo").fontWeight(.semibold).frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.paper)
        .sensoryFeedback(result.ok ? .success : .error, trigger: shown)
        .onAppear { withAnimation(.spring(response: 0.45, dampingFraction: 0.6)) { shown = true } }
    }
}

/// Una clase en la línea de tiempo: hora, punto en el riel y tarjeta.
struct TimelineRow: View {
    @EnvironmentObject var store: Store
    let entry: ClassEntry
    let state: ClassState
    var isFirst = false
    let isLast: Bool
    var cancelled = false

    // La fila puede crecer para llenar la pantalla (días con pocas clases): hora, punto y contenido van
    // centrados en la tarjeta, y la línea del tiempo cruza la fila completa.
    var body: some View {
        HStack(alignment: .center, spacing: 10) {
            VStack(alignment: .trailing, spacing: 2) {
                Text(clockText(entry.slot.start))
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(Theme.ink)
                Text(clockText(entry.slot.end))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(Theme.inkSoft)
            }
            // "11:00" en negritas no cabía en 46 y se partía en dos renglones; con letra grande se encoge en vez de partirse.
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(width: 52, alignment: .trailing)
            .padding(.bottom, 10)

            VStack(spacing: 0) {
                Rectangle().fill(isFirst ? Color.clear : Theme.line).frame(width: 2).frame(maxHeight: .infinity)
                dot.frame(height: 22)
                Rectangle().fill(isLast ? Color.clear : Theme.line).frame(width: 2).frame(maxHeight: .infinity)
                // El hueco de 10 entre tarjetas: así el punto queda a la altura del centro de la tarjeta.
                Rectangle().fill(isLast ? Color.clear : Theme.line).frame(width: 2, height: 10)
            }
            .frame(width: 22)

            HStack(spacing: 12) {
                Capsule().fill(entry.color).frame(width: 4)
                VStack(alignment: .leading, spacing: 5) {
                    Text(entry.subject.name)
                        .font(.headline)
                        .foregroundStyle(Theme.ink)
                        .strikethrough(cancelled, color: Theme.inkSoft)
                    if cancelled {
                        Label("Cancelada", systemImage: "xmark.circle.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Theme.danger)
                    } else if entry.moved {
                        Label("Cambio de horario solo este día", systemImage: "arrow.left.arrow.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Theme.warn)
                    }
                    if !entry.room.isEmpty {
                        Label(entry.room, systemImage: "mappin.and.ellipse")
                    }
                    // El maestro ve a qué grupo va; el alumno ve quién le da la clase.
                    if store.isTeacher, let g = entry.subject.group {
                        Label(g, systemImage: "person.3")
                    } else if let t = entry.subject.teacher {
                        Label(t, systemImage: "person")
                    }
                    if let bring = entry.subject.bring {
                        Label(bring, systemImage: "backpack").lineLimit(1)
                    }
                }
                .font(.caption)
                .foregroundStyle(Theme.inkSoft)
                Spacer(minLength: 0)
            }
            .padding(12)
            .frame(maxHeight: .infinity)
            .background(Theme.card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay {
                if state == .now {
                    RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(entry.color, lineWidth: 2)
                }
            }
            .padding(.bottom, 10)
        }
        .opacity(state == .past || cancelled ? 0.55 : 1)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityValue(state == .now ? "En curso" : state == .past ? "Terminada" : "")
    }

    @ViewBuilder private var dot: some View {
        if cancelled {
            Image(systemName: "xmark.circle.fill").font(.system(size: 14)).foregroundStyle(Theme.danger)
        } else {
            stateDot
        }
    }

    @ViewBuilder private var stateDot: some View {
        switch state {
        case .now:
            Circle().fill(Theme.pencil).frame(width: 12, height: 12)
                .background(Circle().fill(Theme.pencil.opacity(0.3)).frame(width: 22, height: 22))
        case .past:
            Circle().fill(Theme.inkSoft).frame(width: 9, height: 9)
        case .future:
            Circle().strokeBorder(entry.color, lineWidth: 2.5).frame(width: 12, height: 12)
        }
    }
}

// MARK: - Materias

struct SubjectRow: View {
    let subject: Subject
    var pending = 0

    var body: some View {
        HStack(spacing: 12) {
            Text(subject.name.prefix(1).uppercased())
                .font(.headline)
                .foregroundStyle(.white)
                .frame(width: 40, height: 40)
                .background(subjectColor(subject.color), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(subject.name + (subject.group.map { " · \($0)" } ?? ""))
                    .font(.headline)
                    .foregroundStyle(Theme.ink)
                Text(subject.slots.isEmpty ? "Sin horario" : scheduleSummary(subject.slots))
                    .font(.subheadline)
                    .foregroundStyle(Theme.inkSoft)
                if let t = subject.teacher {
                    Label(t, systemImage: "person").font(.caption).foregroundStyle(Theme.inkSoft)
                }
            }
            Spacer()
            if pending > 0 {
                Text("\(pending)")
                    .font(.caption.bold())
                    .foregroundStyle(Theme.onPrimary)
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(Theme.primary, in: Capsule())
                    .accessibilityLabel("\(pending) tareas pendientes")
            }
        }
        .padding(.vertical, 4)
    }
}

struct SubjectsView: View {
    @EnvironmentObject var store: Store
    @State private var editing: Subject?
    @State private var showSettings = false
    @State private var joining = false
    @State private var dropping: Subject?

    private func pending(_ s: Subject) -> Int {
        store.tasks.filter { $0.subjectID == s.id && !$0.done }.count
    }

    var body: some View {
        NavigationStack {
            List {
                if !store.classes.isEmpty {
                    Section {
                        ForEach(store.classes) { s in
                            SubjectRow(subject: s, pending: pending(s))
                                .listRowBackground(Theme.card)
                                .swipeActions {
                                    Button("Dar de baja", systemImage: "minus.circle") { dropping = s }
                                        .tint(Theme.danger)
                                }
                        }
                    } header: {
                        Text("De la escuela")
                    } footer: {
                        Text("Desliza a la izquierda para dar de baja una clase que no llevas.")
                    }
                }
                if store.tecTlajo != nil {
                    Section {
                        ForEach(store.myCourses) { c in
                            NavigationLink { CourseView(course: c) } label: {
                                HStack(spacing: 12) {
                                    Circle().fill(subjectColor(c.id)).frame(width: 10, height: 10)
                                    Text(c.name).foregroundStyle(Theme.ink)
                                    Spacer()
                                    let n = store.tasks.filter { $0.courseID == c.id && !$0.done }.count
                                    if n > 0 {
                                        Text("\(n)").font(.caption.bold()).foregroundStyle(Theme.onPencil)
                                            .padding(.horizontal, 8).padding(.vertical, 2).background(Theme.pencil, in: Capsule())
                                            .accessibilityLabel("\(n) pendientes")
                                    }
                                }
                            }
                            .listRowBackground(Theme.card)
                        }
                        NavigationLink { OtherCoursesView() } label: {
                            Label("Elegir mis materias", systemImage: "slider.horizontal.3").foregroundStyle(Theme.inkSoft)
                        }
                        .listRowBackground(Theme.card)
                        NavigationLink { CourseSearchView() } label: {
                            Label("Buscar e inscribirme a una materia", systemImage: "magnifyingglass").foregroundStyle(Theme.inkSoft)
                        }
                        .listRowBackground(Theme.card)
                    } header: {
                        Text("TecTlajo")
                    } footer: {
                        Text("Contenido, foros, trabajos y calificaciones de cada materia.")
                    }
                }
                if !store.subjects.isEmpty {
                    Section(store.classes.isEmpty ? "" : "Mías") {
                        ForEach(store.subjects) { s in
                            Button { editing = s } label: { SubjectRow(subject: s, pending: pending(s)) }
                                .listRowBackground(Theme.card)
                        }
                        .onDelete { offsets in
                            for i in offsets { store.delete(subject: store.subjects[i].id) }
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .refreshable { await store.sync(); try? await store.syncTecTlajo() }
            .overlay {
                if store.all.isEmpty && store.tecTlajo == nil {
                    ContentUnavailableView {
                        Label("Sin materias", systemImage: "books.vertical")
                    } description: {
                        Text("Carga tu grupo con el código de la escuela o agrega una materia propia.")
                    } actions: {
                        Button("Cargar con código") { joining = true }.buttonStyle(.borderedProminent)
                    }
                }
            }
            .navigationTitle("Materias")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { AccountMenu() }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Recordatorios", systemImage: "bell") { showSettings = true }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button("Cargar con código", systemImage: "number") { joining = true }
                        Button("Materia propia", systemImage: "plus") { editing = Subject(color: store.all.count) }
                    } label: {
                        Label("Agregar", systemImage: "plus")
                    }
                }
            }
            .sheet(item: $editing) { s in
                SubjectForm(draft: s) { store.upsert($0) }
            }
            .sheet(isPresented: $joining) { JoinView() }
            .sheet(isPresented: $showSettings) {
                PackSettings().presentationDetents([.medium])
            }
            .confirmationDialog("¿Dar de baja \(dropping?.name ?? "")?",
                                isPresented: Binding(get: { dropping != nil }, set: { if !$0 { dropping = nil } }),
                                titleVisibility: .visible) {
                Button("Dar de baja", role: .destructive) {
                    guard let s = dropping else { return }
                    Task {
                        do { try await store.drop(s.id) } catch { store.alert = error.localizedDescription }
                    }
                }
            } message: {
                Text("Deja de salir en tu horario. La puedes volver a cargar con el código del grupo.")
            }
        }
    }
}

struct AccountMenu: View {
    @EnvironmentObject var store: Store
    @Environment(\.openURL) private var openURL
    @State private var deleting = false

    var body: some View {
        Menu {
            if let p = store.session?.profile {
                Text(p.nombre)
                if let c = p.num_control { Text("No. de control \(c)") }
            }
            Button("Aviso de privacidad", systemImage: "hand.raised") { openURL(privacyURL) }
            Button("Cerrar sesión", systemImage: "rectangle.portrait.and.arrow.right") { store.signOut() }
            Divider()
            Button("Eliminar mi cuenta", systemImage: "trash", role: .destructive) { deleting = true }
        } label: {
            Label("Cuenta", systemImage: "person.crop.circle")
        }
        .alert("¿Eliminar tu cuenta?", isPresented: $deleting) {
            Button("Eliminar cuenta", role: .destructive) { Task { await store.deleteAccount() } }
            Button("Cancelar", role: .cancel) {}
        } message: {
            Text("Se borran tu cuenta, tus clases inscritas y lo que guardaste en este teléfono. Los registros de asistencia de la escuela se conservan sin tu nombre. No se puede deshacer.")
        }
    }
}

struct PackSettings: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Aviso de mochila", isOn: $store.packOn)
                    if store.packOn {
                        DatePicker("Hora del aviso", selection: Binding(
                            get: { Calendar.current.date(bySettingHour: store.packMinutes / 60, minute: store.packMinutes % 60, second: 0, of: .now)! },
                            set: { store.packMinutes = minutes($0) }
                        ), displayedComponents: .hourAndMinute)
                    }
                } footer: {
                    Text("La noche anterior te aviso qué clases tienes mañana, con su salón y lo que debes llevar. Solo avisa si mañana tienes clases. Además, cada clase te avisa 10 minutos antes.")
                }
                .listRowBackground(Theme.card)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Recordatorios")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Listo") { dismiss() } }
        }
    }
}

/// Agrupa los bloques con la misma hora: "Lun · Mié 8:00–9:00" y "Vie 10:00–12:00".
func slotGroups(_ slots: [Slot]) -> [(key: String, slots: [Slot])] {
    var order: [String] = []
    var dict: [String: [Slot]] = [:]
    for s in slots.sorted(by: { minutes($0.start) < minutes($1.start) }) {
        let k = "\(minutes(s.start))-\(minutes(s.end))"
        if dict[k] == nil { order.append(k) }
        dict[k, default: []].append(s)
    }
    return order.map { (key: $0, slots: dict[$0]!) }
}

func daysText(_ slots: [Slot]) -> String {
    slots.sorted { weekOrder.firstIndex(of: $0.weekday)! < weekOrder.firstIndex(of: $1.weekday)! }
        .map { shortDay($0.weekday) }.joined(separator: " · ")
}

func scheduleSummary(_ slots: [Slot]) -> String {
    slotGroups(slots).map { "\(daysText($0.slots)) \(timeRange($0.slots[0].start, $0.slots[0].end))" }.joined(separator: "  |  ")
}

struct SubjectForm: View {
    @State var draft: Subject
    var onSave: (Subject) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var adding = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Nombre de la materia", text: $draft.name)
                    TextField("Salón (opcional)", text: $draft.room)
                    TextField("Qué llevar: cuaderno, calculadora… (opcional)",
                              text: Binding(get: { draft.bring ?? "" }, set: { draft.bring = $0.isEmpty ? nil : $0 }),
                              axis: .vertical)
                }
                .listRowBackground(Theme.card)
                Section("Color") {
                    HStack {
                        ForEach(palette.indices, id: \.self) { i in
                            Button { withAnimation(.snappy) { draft.color = i } } label: {
                                Circle().fill(palette[i]).frame(width: 30, height: 30)
                                    .overlay {
                                        if draft.color % palette.count == i {
                                            Image(systemName: "checkmark").font(.caption.bold()).foregroundStyle(.white)
                                        }
                                    }
                                    .frame(width: 36, height: 44)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Color \(i + 1)")
                            .accessibilityAddTraits(draft.color % palette.count == i ? .isSelected : [])
                            if i < palette.count - 1 { Spacer(minLength: 0) }
                        }
                    }
                }
                .listRowBackground(Theme.card)
                Section("Horarios") {
                    ForEach(slotGroups(draft.slots), id: \.key) { g in
                        VStack(alignment: .leading) {
                            Text(daysText(g.slots)).font(.headline)
                            Text(timeRange(g.slots[0].start, g.slots[0].end)).foregroundStyle(Theme.inkSoft)
                        }
                    }
                    .onDelete { offsets in
                        let groups = slotGroups(draft.slots)
                        let ids = Set(offsets.flatMap { groups[$0].slots.map(\.id) })
                        draft.slots.removeAll { ids.contains($0.id) }
                    }
                    Button("Agregar horario", systemImage: "plus.circle.fill") { adding = true }
                }
                .listRowBackground(Theme.card)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle(draft.name.isEmpty ? "Nueva materia" : draft.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") { onSave(draft); dismiss() }
                        .fontWeight(.semibold)
                        .disabled(draft.name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .sheet(isPresented: $adding) {
                SlotAdder { days, start, end in
                    for d in days { draft.slots.append(Slot(weekday: d, start: start, end: end)) }
                }
                .presentationDetents([.medium])
            }
        }
    }
}

/// Elige varios días y una hora: crea un bloque por día.
struct SlotAdder: View {
    var onAdd: (Set<Int>, Date, Date) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var days: Set<Int> = []
    @State private var start = Calendar.current.date(bySettingHour: 8, minute: 0, second: 0, of: .now)!
    @State private var end = Calendar.current.date(bySettingHour: 9, minute: 0, second: 0, of: .now)!

    var body: some View {
        NavigationStack {
            Form {
                Section("Días") {
                    HStack {
                        ForEach(weekOrder, id: \.self) { d in
                            let on = days.contains(d)
                            Button {
                                withAnimation(.snappy(duration: 0.2)) { if on { days.remove(d) } else { days.insert(d) } }
                            } label: {
                                Text(dayLetters[d]!).font(.headline)
                                    .frame(width: 40, height: 40)
                                    .background(on ? Theme.primary : Theme.raised, in: Circle())
                                    .foregroundStyle(on ? Theme.onPrimary : Theme.ink)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(dayName(d))
                            .accessibilityAddTraits(on ? .isSelected : [])
                            if d != weekOrder.last { Spacer(minLength: 0) }
                        }
                    }
                }
                .listRowBackground(Theme.card)
                Section("Hora") {
                    DatePicker("Inicio", selection: $start, displayedComponents: .hourAndMinute)
                    DatePicker("Fin", selection: $end, displayedComponents: .hourAndMinute)
                }
                .listRowBackground(Theme.card)
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .onChange(of: start) { end = start.addingTimeInterval(3600) }
            .navigationTitle("Nuevo horario")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Agregar") { onAdd(days, start, end); dismiss() }
                        .fontWeight(.semibold)
                        .disabled(days.isEmpty || minutes(end) <= minutes(start))
                }
            }
        }
    }
}
