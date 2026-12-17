import HorarioShared
import PhotosUI
import QuickLook
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

// MARK: - Portadas

enum CoverStyle: String, CaseIterable, Identifiable {
    case none = "Sin portada", institutional = "Institucional", classic = "Clásica", modern = "Moderna", side = "Lateral", simple = "Sencilla"
    var id: Self { self }
}

/// Datos de la portada; salen de TecTlajo y el alumno los puede corregir antes de enviar.
struct CoverInfo {
    var student = ""
    var control = ""
    var career = ""
    var course = ""
    var teacher = ""
    var title = ""
    var comment = ""
    var date = Date.now
    var dateText: String { date.formatted(Date.FormatStyle(date: .long).locale(Locale(identifier: "es_MX"))) }
}

private let page = CGRect(x: 0, y: 0, width: 612, height: 792)   // carta, en puntos
private let green = UIColor(hex: 0x2D6A5A)
private let yellow = UIColor(hex: 0xE2B13C)
private let ink = UIColor(hex: 0x1D2925)
private let soft = UIColor(hex: 0x56665F)

/// Escribe un texto que se ajusta al ancho dado y regresa cuánto alto ocupó.
@discardableResult
private func draw(_ s: String, _ font: UIFont, _ color: UIColor, x: CGFloat, y: CGFloat, width: CGFloat,
                  align: NSTextAlignment = .left) -> CGFloat {
    guard !s.isEmpty else { return 0 }
    let p = NSMutableParagraphStyle()
    p.alignment = align
    p.lineBreakMode = .byWordWrapping
    let text = NSAttributedString(string: s, attributes: [.font: font, .foregroundColor: color, .paragraphStyle: p])
    let h = ceil(text.boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude),
                                   options: .usesLineFragmentOrigin, context: nil).height)
    text.draw(with: CGRect(x: x, y: y, width: width, height: h), options: .usesLineFragmentOrigin, context: nil)
    return h
}

private func bold(_ size: CGFloat) -> UIFont { .systemFont(ofSize: size, weight: .bold) }
private func regular(_ size: CGFloat) -> UIFont { .systemFont(ofSize: size) }

/// Pega un logo respetando su proporción; se da el alto o el ancho. Regresa el tamaño que ocupó.
@discardableResult
private func logo(_ img: UIImage, x: CGFloat, y: CGFloat, height: CGFloat? = nil, width: CGFloat? = nil, alpha: CGFloat = 1) -> CGSize {
    let r = img.size.width / img.size.height
    let size = height.map { CGSize(width: $0 * r, height: $0) } ?? CGSize(width: width ?? 100, height: (width ?? 100) / r)
    img.draw(in: CGRect(origin: CGPoint(x: x, y: y), size: size), blendMode: .normal, alpha: alpha)
    return size
}

/// Ancho entre alto, para alinear un logo a la derecha.
private func ratio(_ img: UIImage) -> CGFloat { img.size.width / max(img.size.height, 1) }

private let school = "INSTITUTO TECNOLÓGICO DE TLAJOMULCO"
private let mint = UIColor(hex: 0xE4F2EC)
private func caps(_ size: CGFloat) -> UIFont { .systemFont(ofSize: size, weight: .semibold) }

/// Datos de la portada en renglones "Etiqueta / valor", sin los que van vacíos.
private func detailRows(_ i: CoverInfo) -> [(String, String)] {
    [("Alumno", i.student), ("Número de control", i.control), ("Profesor", i.teacher)].filter { !$0.1.isEmpty }
}

/// Etiqueta chica arriba y valor abajo; regresa la nueva altura.
private func stacked(_ rows: [(String, String)], x: CGFloat, y: CGFloat, width: CGFloat, align: NSTextAlignment = .left,
                     valueSize: CGFloat = 15, gap: CGFloat = 14) -> CGFloat {
    var y = y
    for (k, v) in rows {
        y += draw(k.uppercased(), caps(9.5), soft, x: x, y: y, width: width, align: align) + 2
        y += draw(v, .systemFont(ofSize: valueSize, weight: .semibold), ink, x: x, y: y, width: width, align: align) + gap
    }
    return y
}

/// Dibuja la portada en el contexto actual (sirve igual para el PDF y para la miniatura).
private func drawCover(_ style: CoverStyle, _ i: CoverInfo) {
    let place = "Tlajomulco de Zúñiga, Jalisco · \(i.dateText)"
    switch style {
    case .none:
        return

    // Encabezado con los dos logos, todo centrado y los datos abajo con etiqueta: la portada escolar de siempre.
    case .institutional:
        logo(Logos.tecnm, x: 48, y: 42, height: 56)
        logo(Logos.ittjSimbolo, x: 564 - 66 * ratio(Logos.ittjSimbolo), y: 38, height: 66)
        green.setFill(); UIRectFill(CGRect(x: 48, y: 120, width: 516, height: 2.5))
        yellow.setFill(); UIRectFill(CGRect(x: 48, y: 125, width: 516, height: 1))
        var y: CGFloat = 150
        y += draw(school, bold(15), ink, x: 48, y: y, width: 516, align: .center) + 4
        draw(i.career, regular(12), soft, x: 48, y: y, width: 516, align: .center)
        y = 300
        y += draw(i.course.uppercased(), caps(13), green, x: 70, y: y, width: 472, align: .center) + 12
        draw(i.title, bold(28), ink, x: 70, y: y, width: 472, align: .center)
        y = 545
        for (k, v) in detailRows(i) {
            let h = draw("\(k):", bold(12), soft, x: 120, y: y + 1, width: 140)
            y += max(h, draw(v, regular(13), ink, x: 262, y: y, width: 250)) + 10
        }
        draw(i.comment, .italicSystemFont(ofSize: 12), soft, x: 120, y: y + 6, width: 392)
        draw(place, regular(11), soft, x: 48, y: 730, width: 516, align: .center)

    // Marco doble verde y amarillo, logo TecNM arriba y el símbolo del ITTJ como marca de agua.
    case .classic:
        green.setStroke()
        let outer = UIBezierPath(rect: page.insetBy(dx: 24, dy: 24)); outer.lineWidth = 3; outer.stroke()
        yellow.setStroke()
        let inner = UIBezierPath(rect: page.insetBy(dx: 32, dy: 32)); inner.lineWidth = 1; inner.stroke()
        logo(Logos.ittjSimbolo, x: 141, y: 255, width: 330, alpha: 0.07)
        let t = logo(Logos.tecnm, x: 306 - 100, y: 60, width: 200)
        var y: CGFloat = 60 + t.height + 18
        y += draw(school, bold(14), ink, x: 60, y: y, width: 492, align: .center) + 3
        draw(i.career, regular(12), soft, x: 60, y: y, width: 492, align: .center)
        y = 330
        y += draw(i.title, bold(28), ink, x: 76, y: y, width: 460, align: .center) + 12
        draw(i.course, regular(17), green, x: 76, y: y, width: 460, align: .center)
        let end = stacked(detailRows(i), x: 76, y: 545, width: 460, align: .center, valueSize: 14, gap: 10)
        draw(i.comment, .italicSystemFont(ofSize: 12), soft, x: 76, y: end + 2, width: 460, align: .center)
        draw(place, regular(11), soft, x: 60, y: 722, width: 492, align: .center)

    // Franja blanca con logos, banda verde con materia y título, y los datos abajo.
    case .modern:
        logo(Logos.tecnm, x: 48, y: 30, height: 48)
        logo(Logos.ittjSimbolo, x: 564 - 56 * ratio(Logos.ittjSimbolo), y: 26, height: 56)
        green.setFill(); UIRectFill(CGRect(x: 0, y: 104, width: 612, height: 290))
        yellow.setFill(); UIRectFill(CGRect(x: 0, y: 394, width: 612, height: 8))
        var y: CGFloat = 150
        y += draw(i.course.uppercased(), caps(13), UIColor(white: 1, alpha: 0.85), x: 56, y: y, width: 500) + 12
        draw(i.title, bold(32), .white, x: 56, y: y, width: 500)
        let end = stacked(detailRows(i) + [("Fecha", i.dateText)], x: 56, y: 440, width: 500)
        draw(i.comment, regular(12), soft, x: 56, y: end + 2, width: 500)
        draw("Instituto Tecnológico de Tlajomulco · TecNM" + (i.career.isEmpty ? "" : " · \(i.career)"),
             regular(10), soft, x: 56, y: 744, width: 500)

    // Columna verde clara a la izquierda con los logos; el texto a la derecha.
    case .side:
        mint.setFill(); UIRectFill(CGRect(x: 0, y: 0, width: 172, height: 792))
        green.setFill(); UIRectFill(CGRect(x: 172, y: 0, width: 4, height: 792))
        logo(Logos.ittj, x: 26, y: 48, width: 120)
        logo(Logos.tecnm, x: 21, y: 690, width: 130)
        var y: CGFloat = 70
        y += draw("Instituto Tecnológico de Tlajomulco", bold(14), green, x: 210, y: y, width: 352) + 3
        draw(i.career, regular(11), soft, x: 210, y: y, width: 352)
        y = 270
        y += draw(i.course.uppercased(), caps(12), soft, x: 210, y: y, width: 352) + 10
        y += draw(i.title, bold(30), ink, x: 210, y: y, width: 352) + 16
        yellow.setFill(); UIRectFill(CGRect(x: 210, y: y, width: 56, height: 4))
        let end = stacked(detailRows(i), x: 210, y: 520, width: 352)
        draw(i.comment, regular(12), soft, x: 210, y: end + 2, width: 352)
        draw(place, regular(10.5), soft, x: 210, y: 735, width: 352)

    // Sin logos: lo mínimo para identificar el trabajo.
    case .simple:
        draw("TecNM campus Tlajomulco", regular(11), soft, x: 72, y: 60, width: 300)
        draw(i.dateText, regular(11), soft, x: 300, y: 60, width: 240, align: .right)
        var y: CGFloat = 250
        y += draw(i.title, bold(28), ink, x: 72, y: y, width: 468) + 10
        y += draw(i.course, regular(16), green, x: 72, y: y, width: 468) + 22
        green.setFill(); UIRectFill(CGRect(x: 72, y: y, width: 60, height: 3))
        y += 24
        for (k, v) in detailRows(i) {
            y += draw("\(k): \(v)", regular(13), ink, x: 72, y: y, width: 468) + 8
        }
        draw(i.comment, regular(12), soft, x: 72, y: y + 10, width: 468)
    }
}

/// Miniatura de la portada para elegirla.
private func coverThumbnail(_ style: CoverStyle, _ info: CoverInfo) -> UIImage {
    UIGraphicsImageRenderer(size: page.size).image { ctx in
        UIColor.white.setFill(); ctx.fill(page)
        drawCover(style, info)
    }
}

/// Une portada y fotos en un PDF tamaño carta.
private func makePDF(pages: [UIImage], cover: CoverStyle, info: CoverInfo, name: String) throws -> URL {
    let url = FileManager.default.temporaryDirectory.appending(path: name)
    try UIGraphicsPDFRenderer(bounds: page).writePDF(to: url) { ctx in
        if cover != .none { ctx.beginPage(); drawCover(cover, info) }
        for img in pages {
            ctx.beginPage()
            let area = page.insetBy(dx: 24, dy: 24)
            let s = min(area.width / img.size.width, area.height / img.size.height)
            let size = CGSize(width: img.size.width * s, height: img.size.height * s)
            img.draw(in: CGRect(x: area.midX - size.width / 2, y: area.midY - size.height / 2, width: size.width, height: size.height))
        }
    }
    return url
}

/// Fotos más ligeras: a lo mucho 1800 px y JPEG, para que el PDF no pase el límite de la plataforma.
private func shrink(_ img: UIImage) -> UIImage {
    let s = min(1, 1800 / max(img.size.width, img.size.height))
    let size = CGSize(width: img.size.width * s, height: img.size.height * s)
    let small = UIGraphicsImageRenderer(size: size).image { _ in img.draw(in: CGRect(origin: .zero, size: size)) }
    return small.jpegData(compressionQuality: 0.7).flatMap(UIImage.init(data:)) ?? small
}

/// Nombre de archivo válido: sin / \ : * ? " < > |.
private func safeName(_ s: String) -> String {
    let bad = CharacterSet(charactersIn: "/\\:*?\"<>|\n")
    let n = s.components(separatedBy: bad).joined(separator: " ").trimmingCharacters(in: .whitespaces)
    return String((n.isEmpty ? "Tarea" : n).prefix(80))
}

// MARK: - Escáner de documentos (recorta y endereza las hojas)

struct DocumentScanner: UIViewControllerRepresentable {
    var done: ([UIImage]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }
    func makeUIViewController(context: Context) -> VNDocumentCameraViewController {
        let v = VNDocumentCameraViewController()
        v.delegate = context.coordinator
        return v
    }
    func updateUIViewController(_ v: VNDocumentCameraViewController, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, @preconcurrency VNDocumentCameraViewControllerDelegate {
        let done: ([UIImage]) -> Void
        init(done: @escaping ([UIImage]) -> Void) { self.done = done }

        func documentCameraViewController(_ c: VNDocumentCameraViewController, didFinishWith scan: VNDocumentCameraScan) {
            done((0..<scan.pageCount).map { scan.imageOfPage(at: $0) })
        }
        func documentCameraViewControllerDidCancel(_ c: VNDocumentCameraViewController) { done([]) }
        func documentCameraViewController(_ c: VNDocumentCameraViewController, didFailWithError error: Error) { done([]) }
    }
}

// MARK: - Elegir fotos de la galería
// ponytail: PhotosPicker de SwiftUI no está disponible al compilar con xtool; se usa el selector de UIKit.

struct PhotoPicker: UIViewControllerRepresentable {
    var done: ([UIImage]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }
    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration()
        config.filter = .images
        config.selectionLimit = 0          // sin límite
        config.selection = .ordered        // en el orden en que se tocaron
        let v = PHPickerViewController(configuration: config)
        v.delegate = context.coordinator
        return v
    }
    func updateUIViewController(_ v: PHPickerViewController, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, @preconcurrency PHPickerViewControllerDelegate {
        let done: ([UIImage]) -> Void
        init(done: @escaping ([UIImage]) -> Void) { self.done = done }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            let providers = results.map(\.itemProvider)
            Task { @MainActor in
                var images: [UIImage] = []
                for p in providers where p.canLoadObject(ofClass: UIImage.self) {
                    let img: UIImage? = await withCheckedContinuation { c in
                        p.loadObject(ofClass: UIImage.self) { obj, _ in c.resume(returning: obj as? UIImage) }
                    }
                    if let img { images.append(img) }
                }
                done(images)
            }
        }
    }
}

// MARK: - Entregar

struct SubmitView: View {
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    let task: TaskItem
    let info: AssignmentInfo
    var onDone: () -> Void

    @State private var pages: [UIImage] = []
    @State private var files: [URL] = []
    @State private var cover: CoverStyle = .none
    @State private var coverInfo = CoverInfo()
    @State private var fileName = ""
    @State private var accept = false
    @State private var scanning = false
    @State private var picking = false
    @State private var importing = false
    @State private var busy = false
    @State private var error: String?
    @State private var sent = false

    private var a: Assignment { info.assignment }
    private var needsStatement: Bool { a.submissiondrafts == 1 && a.requiresubmissionstatement == 1 }
    private var pdfName: String { safeName(fileName) + ".pdf" }
    private var count: Int { (pages.isEmpty ? 0 : 1) + files.count }

    private func setUp() {
        let perfil = UserDefaults.standard.stringArray(forKey: "tectlajoPerfil") ?? []
        coverInfo = CoverInfo(student: perfil.first ?? "", control: perfil.dropFirst().first ?? "", career: info.career,
                              course: task.course ?? "", teacher: info.teachers, title: a.name)
        fileName = safeName(a.name)
    }

    private func build() throws -> [URL] {
        (pages.isEmpty ? [] : [try makePDF(pages: pages, cover: cover, info: coverInfo, name: pdfName)]) + files
    }

    private func send() {
        busy = true
        error = nil
        Task {
            do {
                guard let t = store.tecTlajo?.token else { throw TecTlajoError.expired }
                let urls = try build()
                if a.maxFiles > 0 && urls.count > a.maxFiles {
                    throw APIError(errorDescription: "Esta tarea acepta \(a.maxFiles) archivo\(a.maxFiles == 1 ? "" : "s") como máximo")
                }
                let bytes = urls.reduce(0) { $0 + ((try? $1.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0) }
                if a.maxBytes > 0 && bytes > a.maxBytes {
                    throw APIError(errorDescription: "Pesa \(bytes / 1_048_576) MB y el límite es \(a.maxBytes / 1_048_576) MB. Quita algunas fotos.")
                }
                try await TecTlajo.submit(t, assignment: a, files: urls, acceptStatement: accept)
                UINotificationFeedbackGenerator().notificationOccurred(.success)
                withAnimation { sent = true }
                onDone()
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }

    var body: some View {
        NavigationStack {
            Group {
                if sent {
                    ContentUnavailableView {
                        Label("¡Tarea entregada!", systemImage: "checkmark.circle.fill").foregroundStyle(Theme.primary)
                    } description: {
                        Text("Ya está en TecTlajo. Puedes revisarla en la pantalla de la tarea.")
                    } actions: {
                        Button("Listo") { dismiss() }.buttonStyle(.borderedProminent)
                    }
                } else {
                    form
                }
            }
            .background(Theme.paper)
            .navigationTitle("Entregar")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if !sent { ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { dismiss() } } }
            }
        }
        .onAppear(perform: setUp)
        .fullScreenCover(isPresented: $scanning) {
            DocumentScanner { imgs in
                pages += imgs.map(shrink)
                scanning = false
            }
            .ignoresSafeArea()
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            for url in (try? result.get()) ?? [] {
                // Se copia a la app: el archivo original puede estar en iCloud o en otra app.
                let ok = url.startAccessingSecurityScopedResource()
                let dest = FileManager.default.temporaryDirectory.appending(path: url.lastPathComponent)
                try? FileManager.default.removeItem(at: dest)
                if (try? FileManager.default.copyItem(at: url, to: dest)) != nil { files.append(dest) }
                if ok { url.stopAccessingSecurityScopedResource() }
            }
        }
        .sheet(isPresented: $picking) {
            PhotoPicker { imgs in
                pages += imgs.map(shrink)
                picking = false
            }
            .ignoresSafeArea()
        }
    }

    private var form: some View {
        Form {
            Section {
                if !pages.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(pages.indices, id: \.self) { i in
                                Image(uiImage: pages[i]).resizable().scaledToFill()
                                    .frame(width: 70, height: 92).clipShape(RoundedRectangle(cornerRadius: 8))
                                    .overlay(alignment: .topTrailing) {
                                        Button { _ = withAnimation { pages.remove(at: i) } } label: {
                                            Image(systemName: "xmark.circle.fill").font(.title3).symbolRenderingMode(.palette)
                                                .foregroundStyle(.white, Theme.danger)
                                        }
                                        .offset(x: 6, y: -6)
                                        .accessibilityLabel("Quitar página \(i + 1)")
                                    }
                            }
                        }
                        .padding(.vertical, 8).padding(.trailing, 8)
                    }
                }
                if VNDocumentCameraViewController.isSupported {
                    Button("Escanear hojas con la cámara", systemImage: "doc.viewfinder") { scanning = true }
                }
                Button("Elegir fotos", systemImage: "photo.on.rectangle") { picking = true }
                Button("Adjuntar archivo (PDF, Word…)", systemImage: "paperclip") { importing = true }
                ForEach(files, id: \.self) { f in
                    Label(f.lastPathComponent, systemImage: "doc").foregroundStyle(Theme.ink)
                        .swipeActions { Button("Quitar", role: .destructive) { files.removeAll { $0 == f } } }
                }
            } header: {
                Text("Tu trabajo")
            } footer: {
                Text(pages.isEmpty ? "Las fotos se juntan en un solo PDF, una por hoja."
                     : "\(pages.count) foto\(pages.count == 1 ? "" : "s") → 1 PDF")
            }
            .listRowBackground(Theme.card)

            if !pages.isEmpty {
                Section("Portada") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
                            ForEach(CoverStyle.allCases) { s in
                                Button { withAnimation(.snappy) { cover = s } } label: {
                                    VStack(spacing: 6) {
                                        Group {
                                            if s == .none {
                                                Image(systemName: "nosign").font(.title).foregroundStyle(Theme.inkSoft)
                                                    .frame(width: 76, height: 98).background(Theme.raised)
                                            } else {
                                                Image(uiImage: coverThumbnail(s, coverInfo)).resizable().frame(width: 76, height: 98)
                                            }
                                        }
                                        .clipShape(RoundedRectangle(cornerRadius: 6))
                                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(cover == s ? Theme.primary : Theme.line, lineWidth: cover == s ? 3 : 1))
                                        Text(s.rawValue).font(.caption.weight(cover == s ? .bold : .regular)).foregroundStyle(Theme.ink)
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 6)
                    }
                    if cover != .none {
                        TextField("Alumno", text: $coverInfo.student)
                        TextField("Número de control", text: $coverInfo.control)
                        TextField("Carrera", text: $coverInfo.career)
                        TextField("Materia", text: $coverInfo.course)
                        TextField("Profesor", text: $coverInfo.teacher)
                        TextField("Título de la tarea", text: $coverInfo.title, axis: .vertical)
                        DatePicker("Fecha", selection: $coverInfo.date, displayedComponents: .date)
                        TextField("Comentario o integrantes (opcional)", text: $coverInfo.comment, axis: .vertical)
                    }
                }
                .listRowBackground(Theme.card)

                Section {
                    HStack {
                        TextField("Nombre del archivo", text: $fileName)
                        Text(".pdf").foregroundStyle(Theme.inkSoft)
                    }
                    Menu {
                        Button("Nombre de la tarea") { fileName = safeName(a.name) }
                        Button("Tarea - Alumno") { fileName = safeName("\(a.name) - \(coverInfo.student)") }
                        Button("NúmeroDeControl_Tarea") { fileName = safeName("\(coverInfo.control)_\(a.name)") }
                    } label: {
                        Label("Usar un formato", systemImage: "textformat")
                    }
                    Button("Ver el PDF", systemImage: "eye") {
                        do { showPreview(try makePDF(pages: pages, cover: cover, info: coverInfo, name: pdfName)) }
                        catch { self.error = error.localizedDescription }
                    }
                } header: {
                    Text("Nombre del archivo")
                } footer: {
                    Text("Revisa en las indicaciones si el maestro pide un nombre especial.")
                }
                .listRowBackground(Theme.card)
            }

            if needsStatement {
                Section {
                    Toggle(isOn: $accept) {
                        Text(plainText(a.submissionstatement ?? "Confirmo que este trabajo es mío.")).font(.footnote)
                    }
                }
                .listRowBackground(Theme.card)
            }

            Section {
                if !info.status.files.isEmpty {
                    Label("Reemplaza los archivos que ya subiste.", systemImage: "arrow.triangle.2.circlepath")
                        .font(.footnote).foregroundStyle(Theme.warn)
                }
                if let error {
                    Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(Theme.danger)
                }
                Button(action: send) {
                    HStack {
                        Spacer()
                        if busy { ProgressView().tint(Theme.onPrimary) }
                        Text(busy ? "Enviando…" : "Enviar a TecTlajo").fontWeight(.semibold)
                        Spacer()
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(busy || count == 0 || (needsStatement && !accept))
                .listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
    }
}
