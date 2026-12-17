import Foundation
import HorarioShared
import SwiftUI

// Cambios de horario de un solo día entre maestros (supabase/09_cambios_clase.sql):
// adelantar una clase a un horario que quedó libre, o intercambiar dos clases con otro maestro.

/// Una clase (bloque) que un día se da en otro horario.
struct ClassChange: Decodable, Identifiable, Sendable {
    let id: UUID
    let bloque_id: UUID
    let fecha: String
    let nueva_fecha: String
    let inicio: String
    let fin: String
    let motivo: String
    let aula: Name?
}

/// Un horario que quedó libre porque cancelaron esa clase.
struct FreeSlot: Decodable, Identifiable, Sendable, Hashable {
    let bloque_id: UUID
    let clase_id: UUID
    let fecha: String
    let materia: String
    let grupo: String
    let inicio: String
    let fin: String
    let aula: String?
    var id: String { "\(bloque_id)-\(fecha)" }
}

/// Un bloque del grupo, como lo regresa bloques_del_grupo().
struct GroupBlock: Decodable, Sendable {
    let bloque_id: UUID
    let clase_id: UUID
    let materia: String
    let maestro_id: UUID?
    let maestro: String?
    let dia: Int            // 1 = lunes ... 7 = domingo
    let inicio: String
    let fin: String
    let aula: String?
}

/// Una vez concreta de una clase: un bloque en una fecha.
struct ClassSession: Hashable, Identifiable, Sendable {
    let bloque: UUID
    let materia: String
    let maestro: String?
    let fecha: String       // "2026-11-17"
    let inicio: String
    let fin: String
    let aula: String?
    var id: String { "\(bloque)-\(fecha)" }
    var text: String { "\(materia) · \(dayText(fecha)), \(hm(inicio))–\(hm(fin))" }
}

struct ChangeRequest: Decodable, Identifiable, Sendable {
    let id: UUID
    let para_maestro: UUID
    let estado: String
    let mensaje: String?
    let fecha_de: String
    let fecha_para: String
    let de: Name?
    let para: Name?
    let bloque_de: Ref?
    let bloque_para: Ref?
    struct Ref: Decodable, Sendable {
        let inicio: String
        let fin: String
        let clase: C?
        struct C: Decodable, Sendable { let materia: Name? }
    }
}

/// "08:00:00" → "8:00".
func hm(_ s: String) -> String {
    let p = s.split(separator: ":").compactMap { Int($0) }
    return p.count >= 2 ? String(format: "%d:%02d", p[0], p[1]) : s
}

/// "2026-11-17" → "martes 17 nov".
func dayText(_ s: String) -> String {
    guard let d = parseDay(s) else { return s }
    return d.formatted(Date.FormatStyle().weekday(.wide).day().month(.abbreviated).locale(Locale(identifier: "es_MX")))
}

/// Las fechas de los próximos `days` días (desde `from`) en que toca un bloque de ese día (1 = lunes).
func occurrences(ofISODay day: Int, from: Date, days: Int = 14) -> [String] {
    let cal = Calendar.current
    return (0...days).compactMap { i in
        let d = cal.date(byAdding: .day, value: i, to: from)!
        return isoDay(d) == day ? dayString(d) : nil
    }
}

private func isoDay(_ d: Date) -> Int { (Calendar.current.component(.weekday, from: d) + 5) % 7 + 1 }

extension Store {
    func rpc<T: Decodable>(_ name: String, _ body: [String: Any] = [:]) async throws -> T {
        try JSONDecoder().decode(T.self, from: try await raw("rest/v1/rpc/\(name)", method: "POST", body: body))
    }

    /// Cambios de las últimas semanas y las próximas, para armar el horario de cada día.
    func loadChanges() async {
        let since = dayString(.now - 7 * 86400)
        if let c: [ClassChange] = try? await get(
            "rest/v1/cambios_clase?or=(fecha.gte.\(since),nueva_fecha.gte.\(since))&select=id,bloque_id,fecha,nueva_fecha,inicio,fin,motivo,aula:aulas(nombre)") {
            changes = c
        }
    }
}


// MARK: - Pantalla del maestro
// Tres pasos: grupo → materia tuya → día y a dónde se mueve (un horario libre o la clase de otro maestro).

private let shortDays = ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"]

/// "Lun 8:00 · Mié 10:00".
private func scheduleText(_ blocks: [GroupBlock]) -> String {
    blocks.sorted { ($0.dia, $0.inicio) < ($1.dia, $1.inicio) }
        .map { "\(shortDays[max(0, min(6, $0.dia - 1))]) \(hm($0.inicio))" }
        .joined(separator: " · ")
}

/// "2026-11-17" → "martes 17".
private func dayNumber(_ s: String) -> String {
    guard let d = parseDay(s) else { return s }
    return d.formatted(Date.FormatStyle().weekday(.wide).day().locale(Locale(identifier: "es_MX")))
}

private func sessions(_ blocks: [GroupBlock], from: Date = .now) -> [ClassSession] {
    blocks.flatMap { b in
        occurrences(ofISODay: b.dia, from: from).map {
            ClassSession(bloque: b.bloque_id, materia: b.materia, maestro: b.maestro, fecha: $0, inicio: b.inicio, fin: b.fin, aula: b.aula)
        }
    }
    .sorted { ($0.fecha, $0.inicio) < ($1.fecha, $1.inicio) }
}

struct ClassChangesView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var free: [FreeSlot] = []
    @State private var requests: [ChangeRequest] = []
    @State private var error: String?
    @State private var busy = false

    private func load() async {
        do {
            free = try await store.rpc("huecos_libres")
            requests = try await store.get(
                "rest/v1/solicitudes_cambio?select=id,para_maestro,estado,mensaje,fecha_de,fecha_para,de:perfiles!de_maestro(nombre),para:perfiles!para_maestro(nombre),"
                + "bloque_de:bloques!bloque_de(inicio,fin,clase:clases(materia:materias(nombre))),"
                + "bloque_para:bloques!bloque_para(inicio,fin,clase:clases(materia:materias(nombre)))&order=creado.desc&limit=30")
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func answer(_ r: ChangeRequest, _ yes: Bool) {
        busy = true
        Task {
            do {
                let _: ChangeRequestResult = try await store.rpc("responder_intercambio", ["p_id": r.id.uuidString.lowercased(), "p_acepta": yes])
                await load()
                await store.sync()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if let error {
                    Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
                }

                let incoming = requests.filter { $0.estado == "pendiente" && $0.para_maestro == UUID(uuidString: store.uid) }
                if !incoming.isEmpty {
                    Section("Te piden un cambio") {
                        ForEach(incoming) { r in
                            VStack(alignment: .leading, spacing: 8) {
                                Text("\(r.de?.nombre ?? "Un maestro") quiere intercambiar").font(.headline).foregroundStyle(Theme.ink)
                                Label("Su clase: \(r.bloque_de?.clase?.materia?.nombre ?? "") · \(dayNumber(r.fecha_de)), \(hm(r.bloque_de?.inicio ?? ""))",
                                      systemImage: "arrow.right")
                                Label("Tu clase: \(r.bloque_para?.clase?.materia?.nombre ?? "") · \(dayNumber(r.fecha_para)), \(hm(r.bloque_para?.inicio ?? ""))",
                                      systemImage: "arrow.left")
                                if let m = r.mensaje, !m.isEmpty { Text("“\(m)”").italic() }
                                HStack {
                                    Button("Aceptar") { answer(r, true) }.buttonStyle(.borderedProminent)
                                    Button("Rechazar", role: .destructive) { answer(r, false) }.buttonStyle(.bordered)
                                }
                                .disabled(busy)
                            }
                            .font(.subheadline).foregroundStyle(Theme.inkSoft)
                            .padding(.vertical, 4)
                        }
                    }
                    .listRowBackground(Theme.card)
                }

                let groups = Dictionary(grouping: store.classes) { $0.group ?? "Sin grupo" }.sorted { $0.key < $1.key }
                Section {
                    if groups.isEmpty {
                        Text("Aún no tienes grupos asignados.").foregroundStyle(Theme.inkSoft)
                    }
                    ForEach(groups, id: \.key) { g in
                        let name = g.key, classes = g.value
                        let libres = free.filter { $0.grupo == name }
                        NavigationLink {
                            GroupChangeView(group: name, classID: classes[0].id, free: libres) { Task { await load(); await store.sync() } }
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "person.3.fill").foregroundStyle(Theme.primary).frame(width: 28)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(name).font(.headline).foregroundStyle(Theme.ink)
                                    Text(classes.map(\.name).sorted().joined(separator: ", "))
                                        .font(.caption).foregroundStyle(Theme.inkSoft).lineLimit(1)
                                }
                                Spacer()
                                if !libres.isEmpty {
                                    Text(libres.count == 1 ? "1 libre" : "\(libres.count) libres")
                                        .font(.caption.weight(.semibold))
                                        .padding(.horizontal, 8).padding(.vertical, 3)
                                        .background(Theme.primary.opacity(0.14), in: Capsule())
                                        .foregroundStyle(Theme.primary)
                                }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                } header: {
                    Text("Elige el grupo")
                } footer: {
                    Text("Ahí ves las materias del grupo y mueves una de tus clases solo por un día.")
                }
                .listRowBackground(Theme.card)

                let sent = requests.filter { !incoming.map(\.id).contains($0.id) }
                if !sent.isEmpty {
                    Section("Historial") {
                        ForEach(sent) { r in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(r.bloque_de?.clase?.materia?.nombre ?? "") ↔ \(r.bloque_para?.clase?.materia?.nombre ?? "")")
                                        .foregroundStyle(Theme.ink)
                                    Text("\(dayNumber(r.fecha_de)) · con \(r.para?.nombre ?? r.de?.nombre ?? "")").font(.caption).foregroundStyle(Theme.inkSoft)
                                }
                                Spacer()
                                Text(["pendiente": "Pendiente", "aceptada": "Aceptada", "rechazada": "Rechazada"][r.estado] ?? r.estado)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(r.estado == "aceptada" ? Theme.primary : r.estado == "rechazada" ? Theme.danger : Theme.warn)
                            }
                        }
                    }
                    .listRowBackground(Theme.card)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle("Cambios de clase")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Listo") { dismiss() } } }
            .task { await load() }
            .refreshable { await load() }
        }
    }
}

private struct ChangeRequestResult: Decodable { let id: UUID }

/// Paso 2: las materias del grupo. Las tuyas se tocan para moverlas; las demás solo se muestran.
struct GroupChangeView: View {
    @EnvironmentObject var store: Store
    let group: String
    let classID: UUID
    let free: [FreeSlot]
    var onDone: () -> Void
    @State private var blocks: [GroupBlock]?
    @State private var error: String?

    var body: some View {
        let me = UUID(uuidString: store.uid)
        let bySubject = Dictionary(grouping: blocks ?? []) { "\($0.materia)|\($0.maestro_id?.uuidString ?? "")" }
            .values.sorted { $0[0].materia < $1[0].materia }
        let mine = bySubject.filter { $0[0].maestro_id == me }
        let others = bySubject.filter { $0[0].maestro_id != me }

        List {
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").foregroundStyle(Theme.warn).listRowBackground(Theme.card)
            }
            if !free.isEmpty {
                Section {
                    ForEach(free) { f in
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("\(dayNumber(f.fecha)), \(hm(f.inicio))–\(hm(f.fin))").foregroundStyle(Theme.ink)
                                Text("Se canceló \(f.materia)").font(.caption).foregroundStyle(Theme.inkSoft)
                            }
                        } icon: {
                            Image(systemName: "calendar.badge.plus").foregroundStyle(Theme.primary)
                        }
                    }
                } header: {
                    Text("Horarios libres")
                } footer: {
                    Text("Elige una de tus materias para pasarla a uno de estos horarios.")
                }
                .listRowBackground(Theme.card)
            }

            if blocks == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            } else {
                Section {
                    if mine.isEmpty { Text("No das clases en este grupo.").foregroundStyle(Theme.inkSoft) }
                    ForEach(mine, id: \.[0].bloque_id) { bs in
                        NavigationLink {
                            MoveClassView(subject: bs[0].materia, mine: bs, group: blocks ?? [], free: free, onDone: onDone)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(bs[0].materia).font(.headline).foregroundStyle(Theme.ink)
                                Text(scheduleText(bs)).font(.caption).foregroundStyle(Theme.inkSoft)
                            }
                            .padding(.vertical, 2)
                        }
                    }
                } header: {
                    Text("Tus materias")
                } footer: {
                    Text("Toca la que quieras cambiar.")
                }
                .listRowBackground(Theme.card)

                if !others.isEmpty {
                    Section("Otras materias del grupo") {
                        ForEach(others, id: \.[0].bloque_id) { bs in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(bs[0].materia).foregroundStyle(Theme.ink)
                                Text([bs[0].maestro, scheduleText(bs)].compactMap { $0 }.joined(separator: " · "))
                                    .font(.caption).foregroundStyle(Theme.inkSoft)
                            }
                        }
                    }
                    .listRowBackground(Theme.card)
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle(group)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            do {
                blocks = try await store.rpc("bloques_del_grupo", ["p_clase": classID.uuidString.lowercased()])
            } catch {
                self.error = error.localizedDescription
                blocks = []
            }
        }
    }
}

/// Paso 3: qué día y a dónde. Un horario libre se toma al instante; la clase de otro maestro se le pide.
struct MoveClassView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let subject: String
    let mine: [GroupBlock]
    let group: [GroupBlock]
    let free: [FreeSlot]
    var onDone: () -> Void

    private enum Target: Hashable {
        case free(FreeSlot)
        case swap(ClassSession)
        var fecha: String { switch self { case .free(let f): f.fecha; case .swap(let s): s.fecha } }
        var inicio: String { switch self { case .free(let f): f.inicio; case .swap(let s): s.inicio } }
    }

    @State private var day: ClassSession?
    @State private var target: Target?
    @State private var message = ""
    @State private var error: String?
    @State private var busy = false
    @State private var done: String?

    @State private var showWeek = false

    /// Con qué se puede cambiar: lo del mismo día va primero; lo del resto de la semana solo si el maestro lo pide.
    private func targets(sameDay: Bool) -> [Target] {
        guard let day, let d = parseDay(day.fecha) else { return [] }
        let monday = Calendar.current.date(byAdding: .day, value: -((Calendar.current.component(.weekday, from: d) + 5) % 7), to: d)!
        let week = Set((0..<7).map { dayString(Calendar.current.date(byAdding: .day, value: $0, to: monday)!) })
        let me = UUID(uuidString: store.uid)
        let swaps = sessions(group.filter { $0.maestro_id != nil && $0.maestro_id != me }, from: .now).map(Target.swap)
        let libres = free.filter { $0.fecha >= dayString(.now) }.map(Target.free)
        return (libres + swaps)
            .filter { sameDay ? $0.fecha == day.fecha : $0.fecha != day.fecha && week.contains($0.fecha) }
            .sorted { ($0.fecha, $0.inicio) < ($1.fecha, $1.inicio) }
    }

    private func row(_ t: Target, withDay: Bool) -> some View {
        Button { withAnimation(.snappy) { target = t } } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    let when = (withDay ? dayNumber(t.fecha).capitalized + ", " : "")
                    switch t {
                    case .free(let f):
                        Text("\(when)\(hm(f.inicio))–\(hm(f.fin)) · Horario libre").foregroundStyle(Theme.ink)
                        Text("Se canceló \(f.materia)").font(.caption).foregroundStyle(Theme.primary)
                    case .swap(let s):
                        Text("\(when)\(hm(s.inicio))–\(hm(s.fin)) · \(s.materia)").foregroundStyle(Theme.ink)
                        Text(s.maestro ?? "").font(.caption).foregroundStyle(Theme.inkSoft)
                    }
                }
                Spacer()
                if target == t { Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.primary) }
            }
        }
    }

    var body: some View {
        List {
            Section {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(sessions(mine)) { s in
                            let on = day == s
                            Button {
                                withAnimation(.snappy) { day = s; target = nil; showWeek = false }
                            } label: {
                                VStack(spacing: 2) {
                                    Text(dayNumber(s.fecha).capitalized).font(.subheadline.weight(.semibold))
                                    Text(hm(s.inicio)).font(.caption)
                                }
                                .padding(.horizontal, 12).padding(.vertical, 8)
                                .background(on ? Theme.primary : Theme.paper, in: RoundedRectangle(cornerRadius: 10))
                                .foregroundStyle(on ? Color.white : Theme.ink)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }
            } header: {
                Text("1. ¿Qué día?")
            }
            .listRowBackground(Theme.card)

            if let day {
                let same = targets(sameDay: true)
                Section {
                    if same.isEmpty {
                        Text("Ese día no hay otras clases del grupo ni horarios libres.").foregroundStyle(Theme.inkSoft)
                    }
                    ForEach(same, id: \.self) { row($0, withDay: false) }
                    if !showWeek {
                        Button("Ver otros días de la semana", systemImage: "calendar") { withAnimation(.snappy) { showWeek = true } }
                            .font(.subheadline).foregroundStyle(Theme.inkSoft)
                    }
                } header: {
                    Text("2. ¿Con cuál la cambias? · \(dayNumber(day.fecha))")
                } footer: {
                    Text("Si eliges la clase de otro maestro, le llega la solicitud y se cambian cuando acepte. Un horario libre se toma al instante.")
                }
                .listRowBackground(Theme.card)

                if showWeek {
                    let rest = targets(sameDay: false)
                    Section("Otros días de la semana") {
                        if rest.isEmpty { Text("No hay más clases del grupo esa semana.").foregroundStyle(Theme.inkSoft) }
                        ForEach(rest, id: \.self) { row($0, withDay: true) }
                    }
                    .listRowBackground(Theme.card)
                }
            }

            if let day, let target {
                Section {
                    Text(summary(day, target)).foregroundStyle(Theme.ink)
                    if case .swap = target {
                        TextField("Mensaje para el maestro (opcional)", text: $message, axis: .vertical)
                    }
                    Button {
                        send(day, target)
                    } label: {
                        Group {
                            if busy { ProgressView() } else {
                                if case .free = target { Text("Mover clase") } else { Text("Enviar solicitud") }
                            }
                        }
                        .frame(maxWidth: .infinity).fontWeight(.semibold)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(busy)
                    .listRowBackground(Color.clear)
                } header: {
                    Text("3. Confirma")
                }
                .listRowBackground(Theme.card)
            }

            if let error { Text(error).foregroundStyle(Theme.danger).listRowBackground(Theme.card) }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.paper)
        .navigationTitle(subject)
        .navigationBarTitleDisplayMode(.inline)
        .alert(done ?? "", isPresented: Binding(get: { done != nil }, set: { if !$0 { done = nil; dismiss() } })) {
            Button("OK") {}
        }
    }

    private func summary(_ d: ClassSession, _ t: Target) -> String {
        let from = "\(dayNumber(d.fecha)) a las \(hm(d.inicio))"
        if t.fecha == d.fecha {
            switch t {
            case .free(let f):
                return "El \(dayNumber(d.fecha)), tu clase de las \(hm(d.inicio)) pasa a las \(hm(f.inicio)). Tus alumnos reciben el aviso."
            case .swap(let s):
                return "Le propones a \(s.maestro ?? "el maestro") intercambiar el \(dayNumber(d.fecha)): tu clase de las \(hm(d.inicio)) por su clase de \(s.materia) de las \(hm(s.inicio))."
            }
        }
        switch t {
        case .free(let f):
            return "Tu clase del \(from) pasa al \(dayNumber(f.fecha)) a las \(hm(f.inicio)). Tus alumnos reciben el aviso."
        case .swap(let s):
            return "Le propones a \(s.maestro ?? "el maestro") cambiar tu clase del \(from) por su clase de \(s.materia) del \(dayNumber(s.fecha)) a las \(hm(s.inicio))."
        }
    }

    private func send(_ d: ClassSession, _ t: Target) {
        busy = true
        error = nil
        Task {
            do {
                switch t {
                case .free(let f):
                    let _: ChangeRequestResult = try await store.rpc("adelantar_clase", [
                        "p_hueco": f.bloque_id.uuidString.lowercased(), "p_fecha": f.fecha,
                        "p_mi_bloque": d.bloque.uuidString.lowercased(), "p_mi_fecha": d.fecha])
                    done = "Clase movida. Tus alumnos ya tienen el aviso."
                case .swap(let s):
                    let _: ChangeRequestResult = try await store.rpc("solicitar_intercambio", [
                        "p_mi_bloque": d.bloque.uuidString.lowercased(), "p_mi_fecha": d.fecha,
                        "p_su_bloque": s.bloque.uuidString.lowercased(), "p_su_fecha": s.fecha, "p_mensaje": message])
                    done = "Solicitud enviada a \(s.maestro ?? "el maestro")."
                }
                onDone()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}
