import HorarioShared
import SwiftUI

// Asistencia de alumnos (supabase/11_asistencia_alumnos.sql). Igual que en Android.
// El alumno escanea el mismo QR fijo del aula cuando su maestro ya registró su llegada;
// el maestro ve la lista de su clase y pone o quita a alguien a mano. Solo se guarda la hora.

/// Un alumno de la lista de una clase y, si marcó, a qué hora y cómo (QR o a mano).
struct ListEntry: Decodable, Identifiable, Sendable {
    let alumno_id: UUID
    let nombre: String
    let num_control: String?
    let marcado: String?
    let origen: String?
    var id: UUID { alumno_id }
    var present: Bool { marcado != nil }
    var time: String? { marcado.flatMap(parseISO).map(clockText) }
}

struct RMarca: Decodable { let bloque_id: UUID; let marcado: String }

extension Store {
    /// El alumno escaneó el QR del aula: marca su asistencia en la clase que toca.
    func markMyAttendance(_ token: String) async {
        do {
            let data = try await raw("rest/v1/rpc/marcar_asistencia_alumno", method: "POST", body: ["p_token": token])
            // Según la versión de PostgREST llega como objeto o como lista de uno.
            let r = try (try? JSONDecoder().decode(RMarca.self, from: data)) ?? JSONDecoder().decode([RMarca].self, from: data).first
            let when = r.flatMap { parseISO($0.marcado) } ?? .now
            if let r { withAnimation(.snappy) { myMarks[r.bloque_id] = when } }
            let s = r.flatMap { subject(ofSlot: $0.bloque_id) }
            scanResult = ScanResult(ok: true, title: "Asistencia registrada",
                                    detail: (s.map { $0.name + "\n" } ?? "") + "a las \(clockText(when))")
        } catch {
            scanResult = ScanResult(ok: false, title: "No se pudo registrar", detail: error.localizedDescription)
        }
    }

    /// Lo que el alumno ya marcó hoy. Si la tabla todavía no existe en la base, no pasa nada.
    func loadMyMarks() async {
        guard !isTeacher,
              let r: [RMarca] = try? await get("rest/v1/asistencia_alumnos?fecha=eq.\(dayString(.now))&select=bloque_id,marcado")
        else { return }
        var m: [UUID: Date] = [:]
        for x in r { if let d = parseISO(x.marcado) { m[x.bloque_id] = d } }
        myMarks = m
    }

    func classList(_ slot: UUID) async throws -> [ListEntry] {
        try await rpc("lista_de_clase", ["p_bloque": slot.uuidString.lowercased()])
    }

    func setPresent(_ slot: UUID, _ student: UUID, _ present: Bool) async throws {
        _ = try await raw("rest/v1/rpc/corregir_asistencia", method: "POST",
                          body: ["p_bloque": slot.uuidString.lowercased(), "p_alumno": student.uuidString.lowercased(), "p_presente": present])
    }
}

/// La lista de asistencia de la clase de ahora, para el maestro: quién marcó y a qué hora; se corrige tocando al alumno.
struct AttendanceSheet: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let entry: ClassEntry
    @State private var list: [ListEntry]?
    @State private var error: String?
    @State private var busy: UUID?

    private func load() async {
        do { list = try await store.classList(entry.slot.id); error = nil } catch { self.error = error.localizedDescription }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if let list {
                        Text("\(list.filter(\.present).count) de \(list.count) marcaron")
                            .font(.headline).foregroundStyle(Theme.primary)
                            .contentTransition(.numericText())
                    }
                    if let error { Label(error, systemImage: "exclamationmark.triangle").font(.caption).foregroundStyle(Theme.warn) }
                } footer: {
                    Text("Los alumnos marcan escaneando el QR del aula. Toca a un alumno para marcarlo o quitarlo.")
                }
                .listRowBackground(Theme.card)

                if let list {
                    if list.isEmpty {
                        Text("Todavía no hay alumnos inscritos en esta clase.").foregroundStyle(Theme.inkSoft).listRowBackground(Theme.card)
                    }
                    Section {
                        ForEach(list) { a in
                            Button {
                                busy = a.id
                                Task {
                                    do { try await store.setPresent(entry.slot.id, a.id, !a.present); await load() }
                                    catch { self.error = error.localizedDescription }
                                    busy = nil
                                }
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(a.nombre).fontWeight(.semibold).foregroundStyle(Theme.ink).lineLimit(1)
                                        Text([a.num_control, a.time.map { a.origen == "maestro" ? "a mano" : "QR · \($0)" }]
                                                .compactMap { $0 }.joined(separator: " · ").ifEmpty("Sin marcar"))
                                            .font(.caption).foregroundStyle(Theme.inkSoft)
                                    }
                                    Spacer()
                                    if busy == a.id { ProgressView() } else {
                                        Image(systemName: a.present ? "checkmark.circle.fill" : "circle")
                                            .font(.title3)
                                            .foregroundStyle(a.present ? Theme.primary : Theme.inkSoft)
                                            .contentTransition(.symbolEffect(.replace))
                                    }
                                }
                            }
                            .disabled(busy != nil)
                        }
                    }
                    .listRowBackground(Theme.card)
                } else if error == nil {
                    ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .refreshable { await load() }
            .navigationTitle("Asistencia")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    VStack(spacing: 0) {
                        Text("Asistencia").font(.headline)
                        Text(entry.subject.name + (entry.subject.group.map { " · \($0)" } ?? ""))
                            .font(.caption).foregroundStyle(Theme.inkSoft).lineLimit(1)
                    }
                }
                ToolbarItem(placement: .confirmationAction) { Button("Listo") { dismiss() }.fontWeight(.semibold) }
            }
            .task { await load() }
            .sensoryFeedback(.selection, trigger: list?.filter(\.present).count)
        }
    }
}

private extension String {
    func ifEmpty(_ other: String) -> String { isEmpty ? other : self }
}
