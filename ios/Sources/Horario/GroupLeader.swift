import Foundation
import HorarioShared
import SwiftUI

// Jefes de grupo (supabase/10_jefes_grupo.sql): avisos al grupo y votaciones. No pueden anular clases.

/// Un aviso del jefe de grupo; si trae opciones, es una votación.
struct GroupPost: Decodable, Identifiable, Sendable {
    let id: UUID
    let grupo_id: UUID
    let autor_id: UUID?
    let texto: String
    let opciones: [String]?
    let cierra: String?
    let creado: String
    let grupo: Name?
    let autor: Name?

    var isPoll: Bool { !(opciones ?? []).isEmpty }
    var closes: Date? { cierra.flatMap(parseISO) }
    var isOpen: Bool { closes.map { $0 > .now } ?? true }
    var created: Date { parseISO(creado) ?? .now }
}

struct LeaderGroup: Decodable, Identifiable, Hashable, Sendable {
    let id: UUID
    let nombre: String
}

private struct MyVote: Decodable { let aviso_id: UUID; let opcion: Int }
private struct VoteCount: Decodable { let opcion: Int; let votos: Int }

extension Store {
    /// Avisos de los últimos 3 días y votaciones abiertas de mis grupos; mis votos; los grupos donde soy jefe.
    func loadGroupPosts() async {
        // Primero, si soy jefe: no debe depender de que carguen los avisos (antes un error ahí escondía "Avisar a mi grupo").
        if !isTeacher, let g: [LeaderGroup] = try? await rpc("mis_grupos_jefe") { leaderGroups = g }
        let since = enc(iso(.now - 14 * 86400))
        // perfiles!autor_id: avisos_grupo también llega a perfiles por votos, y sin decir cuál PostgREST responde PGRST201.
        guard let p: [GroupPost] = try? await get(
            "rest/v1/avisos_grupo?creado=gte.\(since)&select=id,grupo_id,autor_id,texto,opciones,cierra,creado,grupo:grupos(nombre),autor:perfiles!autor_id(nombre)&order=creado.desc&limit=30")
        else { return }
        groupPosts = p.filter { $0.created > .now - 3 * 86400 || ($0.isPoll && $0.isOpen) }
        if let v: [MyVote] = try? await get("rest/v1/votos?select=aviso_id,opcion") {
            myVotes = Dictionary(v.map { ($0.aviso_id, $0.opcion) }, uniquingKeysWith: { a, _ in a })
        }
    }

    func vote(_ post: GroupPost, _ option: Int) async throws {
        _ = try await raw("rest/v1/rpc/votar", method: "POST", body: ["p_aviso": post.id.uuidString.lowercased(), "p_opcion": option])
        myVotes[post.id] = option
    }

    func postToGroup(_ group: UUID, text: String, options: [String]?, closes: Date?) async throws {
        var body: [String: Any] = ["grupo_id": group.uuidString.lowercased(), "autor_id": uid, "texto": text]
        if let options { body["opciones"] = options }
        if let closes { body["cierra"] = iso(closes) }
        do {
            _ = try await raw("rest/v1/avisos_grupo", method: "POST", body: body, prefer: "return=minimal")
        } catch where "\(error)".contains("row-level security") {
            // La base rechaza si ya mandó 5 en la última hora (o si el admin le quitó lo de jefe).
            throw NSError(domain: "Horario", code: 0, userInfo: [NSLocalizedDescriptionKey:
                "Ya mandaste 5 avisos en la última hora (o ya no eres jefe de este grupo). Intenta más tarde."])
        }
        await loadGroupPosts()
    }

    func deleteGroupPost(_ id: UUID) async throws {
        _ = try await raw("rest/v1/avisos_grupo?id=eq.\(id.uuidString.lowercased())", method: "DELETE")
        groupPosts.removeAll { $0.id == id }
    }
}

// MARK: - Tarjeta (horario de alumnos y maestros del grupo)

struct GroupPostCard: View {
    @EnvironmentObject var store: Store
    let post: GroupPost
    @State private var counts: [Int: Int] = [:]
    @State private var busy = false
    @State private var error: String?

    private func loadCounts() async {
        if let r: [VoteCount] = try? await store.rpc("resultados", ["p_aviso": post.id.uuidString.lowercased()]) {
            counts = Dictionary(r.map { ($0.opcion, $0.votos) }, uniquingKeysWith: +)
        }
    }

    var body: some View {
        let mine = store.myVotes[post.id]
        let showResults = mine != nil || !post.isOpen || post.autor_id?.uuidString.lowercased() == store.uid
        let total = max(counts.values.reduce(0, +), 1)
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: post.isPoll ? "chart.bar.fill" : "person.badge.shield.checkmark.fill")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Theme.primary)
                    .frame(width: 38, height: 38)
                    .background(Theme.primary.opacity(0.15), in: Circle())
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text((post.isPoll ? "Votación" : "Jefe de grupo") + " · " + (post.grupo?.nombre ?? ""))
                        .font(.caption.weight(.semibold)).foregroundStyle(Theme.inkSoft)
                    Text(post.texto).font(.subheadline.weight(.medium)).foregroundStyle(Theme.ink)
                    Text([post.autor?.nombre, post.created.formatted(.relative(presentation: .named))].compactMap { $0 }.joined(separator: " · "))
                        .font(.caption).foregroundStyle(Theme.inkSoft)
                }
                Spacer(minLength: 0)
            }

            if let options = post.opciones, !options.isEmpty {
                VStack(spacing: 8) {
                    ForEach(Array(options.enumerated()), id: \.offset) { i, o in
                        Button {
                            busy = true
                            Task {
                                do { try await store.vote(post, i); await loadCounts() } catch { self.error = error.localizedDescription }
                                busy = false
                            }
                        } label: {
                            ZStack(alignment: .leading) {
                                if showResults {
                                    GeometryReader { g in
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .fill(Theme.primary.opacity(mine == i ? 0.28 : 0.12))
                                            .frame(width: g.size.width * CGFloat(counts[i] ?? 0) / CGFloat(total))
                                            // La barra crece suave cuando llegan los resultados o cambia un voto.
                                            .animation(.snappy(duration: 0.45), value: counts)
                                    }
                                }
                                HStack {
                                    if mine == i { Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.primary) }
                                    Text(o).foregroundStyle(Theme.ink)
                                    Spacer()
                                    if showResults { Text("\(counts[i] ?? 0)").font(.subheadline.monospacedDigit()).foregroundStyle(Theme.inkSoft) }
                                }
                                .padding(.horizontal, 12)
                            }
                            .frame(height: 40)
                            .background(Theme.paper, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(busy || !post.isOpen || store.isTeacher)
                    }
                }
                Text(post.isOpen
                     ? (post.closes.map { "Cierra " + $0.formatted(.dateTime.weekday(.wide).hour().minute()) } ?? "Abierta")
                        + (mine == nil ? "" : " · Puedes cambiar tu voto")
                     : "Votación cerrada")
                    .font(.caption).foregroundStyle(Theme.inkSoft)
                if let error { Text(error).font(.caption).foregroundStyle(Theme.danger) }
            }
        }
        .padding(12)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.primary.opacity(0.3), lineWidth: 1) }
        .contextMenu {
            if post.autor_id?.uuidString.lowercased() == store.uid {
                Button("Borrar", systemImage: "trash", role: .destructive) { Task { try? await store.deleteGroupPost(post.id) } }
            }
        }
        .task { if post.isPoll { await loadCounts() } }
    }
}

// MARK: - Formulario del jefe

struct GroupPostForm: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    var poll = false
    @State private var group: LeaderGroup?
    @State private var text = ""
    @State private var isPoll = false
    @State private var options = ["", ""]
    @State private var closes = true
    @State private var closeDate = Date.now + 86400
    @State private var busy = false
    @State private var error: String?

    private var clean: [String] { options.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }
    private var ready: Bool {
        group != nil && !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && (!isPoll || clean.count >= 2)
    }

    var body: some View {
        NavigationStack {
            Form {
                if store.leaderGroups.count > 1 {
                    Section {
                        Picker("Grupo", selection: $group) {
                            ForEach(store.leaderGroups) { Text($0.nombre).tag(Optional($0)) }
                        }
                    }
                    .listRowBackground(Theme.card)
                }
                Section {
                    Toggle("Es una votación", isOn: $isPoll.animation(.snappy))
                    TextField(isPoll ? "Pregunta (ej. ¿Qué día hacemos el convivio?)" : "Mensaje para el grupo", text: $text, axis: .vertical)
                        .lineLimit(2...6)
                } footer: {
                    Text("Le llega a todos los alumnos del grupo y lo ven sus maestros. Los jefes de grupo no pueden cancelar clases; eso lo avisa el maestro.")
                }
                .listRowBackground(Theme.card)

                if isPoll {
                    Section("Opciones") {
                        ForEach(options.indices, id: \.self) { i in
                            TextField("Opción \(i + 1)", text: $options[i])
                        }
                        .onDelete { if options.count > 2 { options.remove(atOffsets: $0) } }
                        if options.count < 6 {
                            Button("Agregar opción", systemImage: "plus") { options.append("") }
                        }
                    }
                    .listRowBackground(Theme.card)
                    Section {
                        Toggle("Cierra sola", isOn: $closes)
                        if closes { DatePicker("Cierra", selection: $closeDate, in: Date.now..., displayedComponents: [.date, .hourAndMinute]) }
                    } footer: {
                        Text("Cada alumno vota una vez y puede cambiar su voto mientras siga abierta. Nadie ve quién votó qué.")
                    }
                    .listRowBackground(Theme.card)
                }
                if let error { Text(error).foregroundStyle(Theme.danger).listRowBackground(Theme.card) }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.paper)
            .navigationTitle(isPoll ? "Nueva votación" : "Avisar a mi grupo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    if busy { ProgressView() } else {
                        Button("Enviar") {
                            guard let g = group else { return }
                            busy = true
                            Task {
                                do {
                                    try await store.postToGroup(g.id, text: text.trimmingCharacters(in: .whitespacesAndNewlines),
                                                                options: isPoll ? clean : nil, closes: isPoll && closes ? closeDate : nil)
                                    dismiss()
                                } catch {
                                    self.error = error.localizedDescription
                                }
                                busy = false
                            }
                        }
                        .fontWeight(.semibold)
                        .disabled(!ready)
                    }
                }
            }
            .onAppear {
                isPoll = poll
                if group == nil { group = store.leaderGroups.first }
            }
        }
    }
}
