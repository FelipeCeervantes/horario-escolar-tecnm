import Foundation
import HorarioShared
import UserNotifications

@MainActor
final class Store: ObservableObject {
    /// Una sola instancia: la usa la pantalla y también la revisión en segundo plano.
    static let shared = Store()

    static func backgroundRefresh() async {
        await shared.checkInBackground()
        try? await shared.syncTecTlajo()
        shared.scheduleBackgroundCheck()
    }

    @Published var subjects: [Subject] = [] { didSet { changed() } }   // materias propias del alumno
    @Published var classes: [Subject] = [] { didSet { changed() } }    // clases de la escuela (Supabase)
    @Published var tasks: [TaskItem] = [] { didSet { changed() } }
    @Published var notices: [Notice] = []
    @Published var changes: [ClassChange] = []   // clases que un día se dan en otro horario
    @Published var groupPosts: [GroupPost] = []    // avisos y votaciones del jefe de grupo
    @Published var myVotes: [UUID: Int] = [:]      // votación → opción que elegí
    @Published var leaderGroups: [LeaderGroup] = []   // grupos donde soy jefe
    @Published var session = Keychain.load().flatMap { try? JSONDecoder().decode(Session.self, from: $0) } {
        didSet { Keychain.save(session.flatMap { try? JSONEncoder().encode($0) }) }
    }
    @Published var syncError: String?
    @Published var tecError: String?              // último error al sincronizar TecTlajo
    @Published var alert: String?
    @Published var arrivals: [UUID: Date] = [:]   // hoy: bloque → hora en que el maestro registró su entrada
    @Published var myMarks: [UUID: Date] = [:]    // alumno, hoy: bloque → hora en que marcó su asistencia
    @Published var toast: String?                 // microaviso arriba ("El maestro ya llegó")
    @Published var scanResult: ScanResult?        // resultado del QR para el maestro
    var arrivalsLoaded = false
    /// La renovación de sesión que está en curso, para no pedir dos a la vez.
    var refreshTask: Task<String, Error>?
    // Copias en memoria de lo de TecTlajo: leer el llavero y descifrar JSON en cada redibujo trababa las listas.
    var tecTokenCache: TecTlajo.Token?
    var tecCoursesCache: [TecCourse]?
    // Aviso de "prepara tu mochila": la noche anterior, a esta hora (minutos desde medianoche).
    @Published var packOn = UserDefaults.standard.object(forKey: "packOn") as? Bool ?? true {
        didSet { UserDefaults.standard.set(packOn, forKey: "packOn"); reschedule() }
    }
    @Published var packMinutes = UserDefaults.standard.object(forKey: "packMinutes") as? Int ?? 20 * 60 {
        didSet { UserDefaults.standard.set(packMinutes, forKey: "packMinutes"); reschedule() }
    }

    // Para abrir pantallas desde los widgets (horarioescolar://tareas, ://nueva-tarea, ://horario).
    @Published var tab = 0
    @Published var newTask = false

    /// Todo lo que sale en el horario: lo de la escuela y lo propio.
    var all: [Subject] { classes + subjects }

    init() {
        if let saved = SharedData.load() {
            subjects = saved.subjects
            classes = saved.classes ?? []
            tasks = saved.tasks
        }
        Task { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) }
    }

    func subject(_ id: UUID?) -> Subject? {
        all.first { $0.id == id }
    }

    func isSchool(_ s: Subject) -> Bool {
        classes.contains { $0.id == s.id }
    }

    /// El aviso de "no habrá clase" para esa materia en esa fecha, si lo hay.
    func cancellation(of subjectID: UUID, on date: Date) -> Notice? {
        let day = dayString(date)
        return notices.first { $0.tipo == "sin_clase" && $0.clase_id == subjectID && $0.fecha == day }
    }

    /// La materia a la que pertenece un bloque.
    func subject(ofSlot id: UUID) -> Subject? {
        all.first { $0.slots.contains { $0.id == id } }
    }

    func upsert(_ item: Subject) {
        if let i = subjects.firstIndex(where: { $0.id == item.id }) { subjects[i] = item } else { subjects.append(item) }
    }

    func upsert(_ item: TaskItem) {
        if let i = tasks.firstIndex(where: { $0.id == item.id }) { tasks[i] = item } else { tasks.append(item) }
    }

    func delete(subject id: UUID) {
        subjects.removeAll { $0.id == id }
        for i in tasks.indices where tasks[i].subjectID == id { tasks[i].subjectID = nil }
    }

    private func changed() {
        SharedData.save(Saved(subjects: subjects, tasks: tasks, classes: classes))
        reschedule()
    }

    func open(_ url: URL) {
        switch url.host() {
        case "horario": tab = 0
        case "tareas": tab = 2
        case "nueva-tarea": tab = 2; newTask = true
        // El QR del aula es horarioescolar://asistencia?t=TOKEN; también se puede escanear con la cámara del iPhone.
        // Maestro: registra su llegada. Alumno: marca su asistencia.
        case "asistencia":
            if session != nil { Task { await markAttendance(qrToken(url.absoluteString)) } }
        default: break
        }
    }

    // ponytail: borra y recrea todos los avisos en cada cambio; sobra para decenas de items (iOS permite 64).
    private func reschedule() {
        let center = UNUserNotificationCenter.current()
        center.removeAllPendingNotificationRequests()
        let cal = Calendar.current

        for s in all {
            for slot in s.slots {
                // 10 min antes, cada semana. ponytail: clases a las 00:00-00:09 correrían de día.
                var comps = cal.dateComponents([.hour, .minute], from: slot.start.addingTimeInterval(-600))
                comps.weekday = slot.weekday
                let room = slot.room ?? s.room
                let content = UNMutableNotificationContent()
                content.title = s.name
                content.body = room.isEmpty ? "Empieza en 10 minutos" : "Empieza en 10 min · \(room)"
                content.sound = .default
                let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: true)
                center.add(UNNotificationRequest(identifier: slot.id.uuidString, content: content, trigger: trigger))
            }
        }

        // Noche anterior: un aviso semanal por cada día que tenga clases al día siguiente.
        if packOn {
            for day in 1...7 {
                let tomorrow = day % 7 + 1
                let entries = all
                    .flatMap { s in s.slots.filter { $0.weekday == tomorrow }.map { (s, $0) } }
                    .sorted { minutes($0.1.start) < minutes($1.1.start) }
                if entries.isEmpty { continue }

                var lines = entries.map { s, slot in
                    let room = slot.room ?? s.room
                    return "\(slot.start.formatted(date: .omitted, time: .shortened)) \(s.name)" + (room.isEmpty ? "" : " (\(room))")
                }
                var seen = Set<UUID>()
                let bring = entries.compactMap { s, _ -> String? in
                    guard let b = s.bring, !b.isEmpty, seen.insert(s.id).inserted else { return nil }
                    return "\(s.name): \(b)"
                }
                if !bring.isEmpty { lines.append("Llevar → " + bring.joined(separator: " · ")) }

                let content = UNMutableNotificationContent()
                content.title = "Prepara tu mochila 🎒 · mañana \(entries.count) clase\(entries.count == 1 ? "" : "s")"
                content.body = lines.joined(separator: "\n")
                content.sound = .default
                let comps = DateComponents(hour: packMinutes / 60, minute: packMinutes % 60, weekday: day)
                let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: true)
                center.add(UNNotificationRequest(identifier: "pack-\(day)", content: content, trigger: trigger))
            }
        }

        for t in tasks where t.notify && !t.done && t.due > .now {
            // Las de TecTlajo avisan un día antes (o una hora antes si ya falta menos), para alcanzar a entregarlas.
            var when = t.due
            if t.link != nil { when = [t.due - 86400, t.due - 3600].first { $0 > .now } ?? t.due }
            let content = UNMutableNotificationContent()
            content.title = (subject(t.subjectID)?.name ?? t.course).map { "Pendiente · \($0)" } ?? "Pendiente"
            content.body = t.link == nil ? t.title : "\(t.title) · entrega \(t.due.formatted(.dateTime.weekday(.wide).hour().minute()))"
            content.sound = .default
            let comps = cal.dateComponents([.year, .month, .day, .hour, .minute], from: when)
            let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
            center.add(UNNotificationRequest(identifier: t.id.uuidString, content: content, trigger: trigger))
        }
    }
}

struct ScanResult: Identifiable {
    let id = UUID()
    let ok: Bool
    let title: String
    let detail: String
}

/// El QR trae horarioescolar://asistencia?t=TOKEN; si alguien imprimió solo el token, también sirve.
func qrToken(_ s: String) -> String {
    URLComponents(string: s)?.queryItems?.first { $0.name == "t" }?.value ?? s
}
