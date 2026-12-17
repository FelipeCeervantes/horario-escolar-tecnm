import BackgroundTasks
import Foundation
import HorarioShared
import Security
import SwiftUI
import UserNotifications

// Supabase > Project Settings > API. La "anon key" es pública: los permisos los pone la base (RLS).
let supabaseURL = "https://TU-PROYECTO.supabase.co"
let supabaseKey = "TU-ANON-KEY"
let schoolDomain = "@tlajomulco.tecnm.mx"
// Página pública con el aviso de privacidad y para borrar la cuenta (carpeta web/ publicada en Netlify).
let privacyURL = URL(string: "https://horario-escolar-tlajomulco.netlify.app/privacidad.html")!
let minPassword = 8   // contraseñas nuevas; las cuentas que ya existen pueden tener 6

/// Correo institucional bien escrito: algo antes de la arroba y exactamente el dominio de la escuela.
func validEmail(_ mail: String) -> Bool {
    mail.wholeMatch(of: /[a-z0-9._%+-]+@tlajomulco\.tecnm\.mx/) != nil
}
let schoolTZ = TimeZone(identifier: "America/Mexico_City")!

// MARK: - Sesión

struct Profile: Codable, Hashable {
    var nombre: String
    var rol: String
    var num_control: String?
}

struct Session: Codable {
    var access: String
    var refresh: String
    var expires: Date
    var userID: UUID
    var since: Date                  // se pide login otra vez a los 30 días
    var profile: Profile?
}

private struct TokenResponse: Decodable {
    let access_token: String
    let refresh_token: String
    let expires_in: Double
    let user: User
    struct User: Decodable { let id: UUID }
}

struct APIError: LocalizedError {
    let errorDescription: String?
}

/// La sesión (y el token de TecTlajo) viven en el llavero, no en archivos.
enum Keychain {
    private static func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: account]
    }

    static func save(_ data: Data?, account: String = "session") {
        SecItemDelete(query(account) as CFDictionary)
        guard let data else { return }
        var q = query(account)
        q[kSecValueData as String] = data
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(q as CFDictionary, nil)
    }

    static func load(account: String = "session") -> Data? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }
}

// MARK: - Lo que regresa la base

struct Name: Decodable { let nombre: String }

struct RBloque: Decodable {
    let id: UUID
    let dia: Int                     // 1 = lunes ... 7 = domingo
    let inicio: String               // "08:00:00"
    let fin: String
    let aula: Name?
}

struct RClase: Decodable {
    let id: UUID
    let color: Int
    let materia: Name
    let grupo: Name?
    let maestro: Name?
    let bloques: [RBloque]

    var subject: Subject {
        Subject(id: id, name: materia.nombre, room: bloques.first?.aula?.nombre ?? "", color: color,
                slots: bloques.map {
                    Slot(id: $0.id, weekday: $0.dia % 7 + 1, start: clock($0.inicio), end: clock($0.fin), room: $0.aula?.nombre)
                },
                teacher: maestro?.nombre, group: grupo?.nombre)
    }
}

let claseSelect = "id,color,materia:materias(nombre),grupo:grupos(nombre),maestro:perfiles!maestro_id(nombre),bloques(id,dia,inicio,fin,aula:aulas(nombre))"

private struct Inscripcion: Decodable { let clase: RClase }
struct RGrupo: Decodable { let nombre: String; let clases: [RClase] }
struct RAula: Decodable, Hashable { let id: UUID; let nombre: String }
private struct RAlumno: Decodable { let alumno: Profile }
private struct RTarea: Decodable { let id: UUID; let clase_id: UUID; let titulo: String; let entrega: String }
private struct RAsistencia: Decodable { let bloque_id: UUID; let escaneado: String }

struct Notice: Decodable, Identifiable {
    let id: UUID
    let clase_id: UUID
    let tipo: String
    let fecha: String                // "2026-10-20"
    let minutos: Int?
    let texto: String?
    let aula: Name?

    var text: String {
        let main = switch tipo {
        case "sin_clase": "No habrá clase"
        case "tarde": "El maestro llega \(minutos ?? 0) min tarde"
        case "receso": "Receso de \(minutos ?? 0) min"
        case "cambio_aula": "Cambio de aula" + (aula.map { " → \($0.nombre)" } ?? "")
        default: texto ?? ""
        }
        guard tipo != "mensaje", let t = texto, !t.isEmpty else { return main }
        return "\(main) · \(t)"
    }

    var icon: String {
        switch tipo {
        case "sin_clase": "xmark.circle.fill"
        case "tarde": "clock.badge.exclamationmark.fill"
        case "receso": "cup.and.saucer.fill"
        case "cambio_aula": "arrow.triangle.swap"
        default: "megaphone.fill"
        }
    }

    var color: Color { tipo == "sin_clase" ? Theme.danger : tipo == "mensaje" ? Theme.primary : Theme.warn }
}

/// "08:30:00" → hoy a las 8:30 (los Slot solo usan hora y minuto).
func clock(_ s: String) -> Date {
    let p = s.split(separator: ":").compactMap { Int($0) }
    return Calendar.current.date(bySettingHour: p[0], minute: p[1], second: 0, of: .now)!
}

/// Fecha en la zona de la escuela, como la guarda la base: "2026-10-20".
func dayString(_ d: Date) -> String { dayFormatter.string(from: d) }

func parseDay(_ s: String) -> Date? { dayFormatter.date(from: s) }

func iso(_ d: Date) -> String { isoFormatter.string(from: d) }

func parseISO(_ s: String) -> Date? { isoFormatter.date(from: s) ?? isoFractionFormatter.date(from: s) }

// Crear un formateador de fechas es caro y estas funciones se llaman en cada renglón del horario en cada
// redibujo: se crean una sola vez (se pueden usar desde cualquier hilo; aquí nunca se modifican).
nonisolated(unsafe) private let dayFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = schoolTZ
    f.dateFormat = "yyyy-MM-dd"
    return f
}()
nonisolated(unsafe) private let isoFormatter = ISO8601DateFormatter()
nonisolated(unsafe) private let isoFractionFormatter: ISO8601DateFormatter = {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    return f
}()

func enc(_ s: String) -> String {
    s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? s
}

/// Mensajes de Supabase en español.
private let translations = [
    "Invalid login credentials": "Correo o contraseña incorrectos",
    "Email not confirmed": "Primero confirma tu correo (revisa tu bandeja)",
    "User already registered": "Ese correo ya tiene cuenta",
]

// MARK: - Llamadas

extension Store {
    var uid: String { session?.userID.uuidString.lowercased() ?? "" }
    var isTeacher: Bool { session?.profile?.rol == "maestro" }

    func raw(_ path: String, method: String = "GET", body: Any? = nil, prefer: String? = nil,
             auth: Bool = true) async throws -> Data {
        var req = URLRequest(url: URL(string: "\(supabaseURL)/\(path)")!)
        req.httpMethod = method
        req.setValue(supabaseKey, forHTTPHeaderField: "apikey")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let prefer { req.setValue(prefer, forHTTPHeaderField: "Prefer") }
        if auth { req.setValue("Bearer \(try await accessToken())", forHTTPHeaderField: "Authorization") }
        if let body { req.httpBody = try JSONSerialization.data(withJSONObject: body) }

        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            let msg = ["message", "msg", "error_description", "error"].lazy.compactMap { json?[$0] as? String }.first
            throw APIError(errorDescription: msg.map { translations[$0] ?? $0 } ?? "Error del servidor (\(code))")
        }
        return data
    }

    func get<T: Decodable>(_ path: String) async throws -> T {
        let data = try await raw(path)
        return try JSONDecoder().decode(T.self, from: data)
    }

    /// Una sola renovación a la vez: si varias llamadas encuentran la sesión vencida, todas esperan la misma.
    /// (Antes cada una renovaba por su lado y, con mala señal, la segunda podía fallar y cerrar la sesión.)
    private func accessToken() async throws -> String {
        guard let s = session else { throw APIError(errorDescription: "Inicia sesión") }
        if s.expires > .now + 60 { return s.access }
        if let running = refreshTask { return try await running.value }
        let task = Task { try await self.renew(s) }
        refreshTask = task
        defer { refreshTask = nil }
        return try await task.value
    }

    private func renew(_ old: Session) async throws -> String {
        var s = old
        let data: Data
        do {
            data = try await raw("auth/v1/token?grant_type=refresh_token", method: "POST",
                                 body: ["refresh_token": s.refresh], auth: false)
        } catch {
            if !(error is URLError) { signOut() }   // sin internet no cierra la sesión
            throw error
        }
        let t = try JSONDecoder().decode(TokenResponse.self, from: data)
        s.access = t.access_token
        s.refresh = t.refresh_token
        s.expires = .now + t.expires_in
        session = s
        return s.access
    }

    // MARK: Sesión

    func signIn(email: String, password: String) async throws {
        let data = try await raw("auth/v1/token?grant_type=password", method: "POST",
                                 body: ["email": email, "password": password], auth: false)
        try await start(data)
    }

    /// Regresa false si Supabase pide confirmar el correo antes de entrar.
    func signUp(email: String, password: String, name: String, control: String) async throws -> Bool {
        let data = try await raw("auth/v1/signup", method: "POST", body: [
            "email": email, "password": password,
            "data": ["nombre": name, "num_control": control.isEmpty ? nil : control].compactMapValues { $0 },
        ] as [String: Any], auth: false)
        guard (try? JSONDecoder().decode(TokenResponse.self, from: data)) != nil else { return false }
        try await start(data)
        return true
    }

    func resetPassword(email: String) async throws {
        _ = try await raw("auth/v1/recover", method: "POST", body: ["email": email], auth: false)
    }

    private func start(_ data: Data) async throws {
        let t = try JSONDecoder().decode(TokenResponse.self, from: data)
        session = Session(access: t.access_token, refresh: t.refresh_token, expires: .now + t.expires_in,
                          userID: t.user.id, since: .now)
        await sync()
    }

    /// Borra la cuenta en Supabase y todo lo de esa cuenta en este teléfono (lo exigen la App Store y Google Play).
    func deleteAccount() async {
        do {
            _ = try await raw("rest/v1/rpc/borrar_mi_cuenta", method: "POST", body: [String: String]())
            signOut()
            subjects = []
            tasks = []
            UserDefaults.standard.removeObject(forKey: "vistos")
            showToast("Tu cuenta se eliminó")
        } catch {
            alert = error.localizedDescription
        }
    }

    func signOut() {
        if let s = session {
            var req = URLRequest(url: URL(string: "\(supabaseURL)/auth/v1/logout?scope=local")!)
            req.httpMethod = "POST"
            req.setValue(supabaseKey, forHTTPHeaderField: "apikey")
            req.setValue("Bearer \(s.access)", forHTTPHeaderField: "Authorization")
            URLSession.shared.dataTask(with: req).resume()
        }
        session = nil
        classes = []
        notices = []
        groupPosts = []
        myVotes = [:]
        leaderGroups = []
        arrivals = [:]
        myMarks = [:]
        arrivalsLoaded = false
        tasks.removeAll { $0.school == true }
    }

    // MARK: Datos

    /// Baja perfil, clases, avisos y tareas del maestro. Sin internet se queda lo guardado.
    func sync() async {
        guard let s = session else { return }
        if s.since < .now - 30 * 86400 { signOut(); return }
        do {
            let profiles: [Profile] = try await get("rest/v1/perfiles?id=eq.\(uid)&select=nombre,rol,num_control")
            session?.profile = profiles.first

            if isTeacher {
                let r: [RClase] = try await get("rest/v1/clases?maestro_id=eq.\(uid)&select=\(claseSelect)")
                classes = r.map(\.subject)
            } else {
                let r: [Inscripcion] = try await get("rest/v1/inscripciones?alumno_id=eq.\(uid)&select=clase:clases(\(claseSelect))")
                classes = r.map(\.clase.subject)
            }

            // Lo demás no depende entre sí: se pide todo a la vez y la sincronización tarda la mitad.
            async let hoy: Void = loadToday()
            async let cambios: Void = loadChanges()
            async let grupo: Void = loadGroupPosts()
            async let tareas: [RTarea] = get(
                "rest/v1/tareas_clase?entrega=gte.\(enc(iso(.now - 30 * 86400)))&select=id,clase_id,titulo,entrega")
            let homework = try await tareas
            try await hoy
            await cambios
            await grupo
            mergeSchoolTasks(homework)
            syncError = nil
        } catch {
            syncError = error.localizedDescription
        }
    }

    /// Avisos próximos y llegadas del maestro de hoy (ligero: dos consultas).
    func loadToday() async throws {
        let n: [Notice] = try await get(
            "rest/v1/avisos?fecha=gte.\(dayString(.now))&select=id,clase_id,tipo,fecha,minutos,texto,aula:aulas(nombre)&order=fecha,creado")
        let a: [RAsistencia] = try await get("rest/v1/asistencias?fecha=eq.\(dayString(.now))&select=bloque_id,escaneado")
        var fresh: [UUID: Date] = [:]
        for r in a { if let d = parseISO(r.escaneado) { fresh[r.bloque_id] = d } }

        // Microavisos al alumno con la app abierta (no al abrirla por primera vez): aviso nuevo o el maestro llegó.
        if arrivalsLoaded && !isTeacher {
            if let nuevo = n.first(where: { a in !notices.contains { $0.id == a.id } }) {
                showToast("\(subject(nuevo.clase_id)?.name ?? "Aviso"): \(nuevo.text)")
            } else if let id = fresh.keys.first(where: { arrivals[$0] == nil }), let s = subject(ofSlot: id) {
                showToast("El maestro de \(s.name) ya llegó")
            }
        }
        withAnimation(.snappy) {
            notices = n
            arrivals = fresh
        }
        arrivalsLoaded = true
        markSeen()
        await loadMyMarks()
    }

    func refreshToday() async {
        guard session != nil else { return }
        try? await loadToday()
    }

    // MARK: Segundo plano (iOS sin push con Apple ID gratuito)

    static let refreshID = "horarioescolar.avisos"

    /// Avisos y tareas que el alumno ya vio o de los que ya se le notificó, para no repetir.
    private var seen: Set<String> {
        get { Set(UserDefaults.standard.stringArray(forKey: "vistos") ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: "vistos") }
    }

    /// Con la app abierta lo que hay ya está a la vista.
    private func markSeen() {
        seen = Set(notices.map(\.id.uuidString) + tasks.filter { $0.school == true }.map(\.id.uuidString)
                   + arrivals.keys.map { arrivalKey($0) })
    }

    /// Una llegada se identifica por bloque y día (el mismo bloque se repite cada semana).
    private func arrivalKey(_ slot: UUID) -> String { "llego-\(slot.uuidString)-\(dayString(.now))" }

    /// Le pide a iOS que despierte la app en unos 15 min (iOS decide cuándo, según el uso).
    func scheduleBackgroundCheck() {
        let r = BGAppRefreshTaskRequest(identifier: Store.refreshID)
        r.earliestBeginDate = .now + 15 * 60
        try? BGTaskScheduler.shared.submit(r)
    }

    /// iOS despertó la app: si hay avisos, tareas nuevas o el maestro ya llegó, se notifica como notificación local.
    func checkInBackground() async {
        guard session != nil, !isTeacher else { return }
        do {
            // Las tres consultas a la vez: en segundo plano iOS da muy poco tiempo.
            async let avisos: [Notice] = get(
                "rest/v1/avisos?fecha=gte.\(dayString(.now))&select=id,clase_id,tipo,fecha,minutos,texto,aula:aulas(nombre)&order=fecha,creado")
            async let tareas: [RTarea] = get(
                "rest/v1/tareas_clase?creado=gte.\(enc(iso(.now - 7 * 86400)))&select=id,clase_id,titulo,entrega")
            async let llegadas: [RAsistencia] = get("rest/v1/asistencias?fecha=eq.\(dayString(.now))&select=bloque_id,escaneado")
            let (n, homework, a) = try await (avisos, tareas, llegadas)
            var vistos = seen
            // Solo de la última hora: si iOS despierta la app tarde, avisar que llegó a las 7 ya no sirve a las 10.
            for r in a where vistos.insert(arrivalKey(r.bloque_id)).inserted {
                guard let s = subject(ofSlot: r.bloque_id), let at = parseISO(r.escaneado), at > .now - 3600 else { continue }
                notifyNow(id: arrivalKey(r.bloque_id), title: s.name, body: "El maestro ya llegó · \(clockText(at))")
            }
            for a in n where vistos.insert(a.id.uuidString).inserted {
                let materia = subject(a.clase_id)?.name ?? "Aviso"
                let dia = a.fecha == dayString(.now) ? "" : parseDay(a.fecha).map { " · " + $0.formatted(.dateTime.weekday(.wide).day()) } ?? ""
                notifyNow(id: a.id.uuidString, title: materia + dia, body: a.text)
            }
            for t in homework where vistos.insert(t.id.uuidString).inserted {
                notifyNow(id: t.id.uuidString, title: "Nueva tarea · \(subject(t.clase_id)?.name ?? "tu clase")", body: t.titulo)
            }
            seen = vistos
            notices = n
        } catch {}
    }

    func notifyNow(id: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "aviso-\(id)", content: content, trigger: nil))
    }

    func showToast(_ text: String) {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        withAnimation(.spring(duration: 0.4)) { toast = text }
        Task {
            try? await Task.sleep(for: .seconds(4))
            withAnimation(.easeOut(duration: 0.3)) { if toast == text { toast = nil } }
        }
    }

    /// Las tareas del maestro se mezclan con las propias; lo de "hecha" y "avisarme" se queda en el teléfono.
    private func mergeSchoolTasks(_ remote: [RTarea]) {
        let old = Dictionary(tasks.filter { $0.school == true }.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var merged = tasks.filter { $0.school != true }
        for r in remote {
            guard let due = parseISO(r.entrega) else { continue }
            var t = TaskItem(id: r.id, title: r.titulo, due: due, subjectID: r.clase_id, school: true)
            if let o = old[r.id] { t.done = o.done; t.notify = o.notify }
            merged.append(t)
        }
        tasks = merged
    }

    // MARK: Alumno

    func group(code: String) async throws -> RGrupo? {
        let r: [RGrupo] = try await get("rest/v1/grupos?codigo=eq.\(enc(code))&select=nombre,clases(\(claseSelect))")
        return r.first
    }

    func enroll(_ ids: [UUID]) async throws {
        _ = try await raw("rest/v1/inscripciones", method: "POST",
                          body: ids.map { ["alumno_id": uid, "clase_id": $0.uuidString.lowercased()] },
                          prefer: "resolution=ignore-duplicates")
        await sync()
    }

    func drop(_ id: UUID) async throws {
        _ = try await raw("rest/v1/inscripciones?alumno_id=eq.\(uid)&clase_id=eq.\(id.uuidString.lowercased())", method: "DELETE")
        classes.removeAll { $0.id == id }
        tasks.removeAll { $0.school == true && $0.subjectID == id }
    }

    // MARK: Maestro

    /// El QR del aula: el maestro registra su llegada y el alumno, su asistencia (supabase/11_asistencia_alumnos.sql).
    func markAttendance(_ token: String) async {
        if !isTeacher { await markMyAttendance(token); return }
        do {
            let data = try await raw("rest/v1/rpc/marcar_asistencia", method: "POST", body: ["p_token": token])
            // La función regresa un registro; según la versión de PostgREST llega como objeto o como lista de uno.
            let r = try (try? JSONDecoder().decode(RAsistencia.self, from: data))
                ?? JSONDecoder().decode([RAsistencia].self, from: data).first
            let when = r.flatMap { parseISO($0.escaneado) } ?? .now
            if let r { withAnimation(.snappy) { arrivals[r.bloque_id] = when } }
            let s = r.flatMap { subject(ofSlot: $0.bloque_id) }
            scanResult = ScanResult(ok: true, title: "Entrada registrada",
                                    detail: (s.map { $0.name + ($0.group.map { " · \($0)" } ?? "") + "\n" } ?? "") + "a las \(clockText(when))")
        } catch {
            scanResult = ScanResult(ok: false, title: "No se pudo registrar", detail: error.localizedDescription)
        }
    }

    func sendNotice(tipo: String, to classIDs: [UUID], date: Date, minutes: Int?, room: UUID?, text: String) async throws {
        let rows: [[String: Any]] = classIDs.map { id in
            var r: [String: Any] = ["clase_id": id.uuidString.lowercased(), "maestro_id": uid, "tipo": tipo, "fecha": dayString(date)]
            if let minutes { r["minutos"] = minutes }
            if let room { r["aula_id"] = room.uuidString.lowercased() }
            if !text.isEmpty { r["texto"] = text }
            return r
        }
        _ = try await raw("rest/v1/avisos", method: "POST", body: rows)
        await sync()
    }

    func deleteNotice(_ id: UUID) async throws {
        _ = try await raw("rest/v1/avisos?id=eq.\(id.uuidString.lowercased())", method: "DELETE")
        notices.removeAll { $0.id == id }
    }

    func sendHomework(title: String, due: Date, to classIDs: [UUID]) async throws {
        let rows = classIDs.map { ["clase_id": $0.uuidString.lowercased(), "titulo": title, "entrega": iso(due)] }
        _ = try await raw("rest/v1/tareas_clase", method: "POST", body: rows)
        await sync()
    }

    func deleteHomework(_ id: UUID) async throws {
        _ = try await raw("rest/v1/tareas_clase?id=eq.\(id.uuidString.lowercased())", method: "DELETE")
        tasks.removeAll { $0.id == id }
    }

    func rooms() async throws -> [RAula] {
        try await get("rest/v1/aulas?select=id,nombre&order=nombre")
    }

    func students(of classID: UUID) async throws -> [Profile] {
        let r: [RAlumno] = try await get(
            "rest/v1/inscripciones?clase_id=eq.\(classID.uuidString.lowercased())&select=alumno:perfiles(nombre,rol,num_control)")
        return r.map(\.alumno).sorted { $0.nombre < $1.nombre }
    }
}
