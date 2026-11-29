// The bottom of the screen: tools allowed for this conversation (with "Ask every time"), the photos being added, the
// message field with Send (or Stop while a reply is written), and the footer.
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct ComposerView: View {
    let state: GhuriChatState
    let labels: GhuriLabels
    let screenWords: GhuriScreenWords
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @State private var picked: [PhotosPickerItem] = []
    @State private var pickerShown = false
    @State private var cameraShown = false
    @State private var sourceChoice = false
    /// The message field's focus, held by the chat view so a tap or a scroll on the messages can close the keyboard.
    var focused: FocusState<Bool>.Binding

    var body: some View {
        let writable = state.canWrite
        let limits = controller.attachmentLimits()
        let ready = state.uploads.contains { $0.status == .ready }
        let pendingUpload = state.uploads.contains { $0.status == .preparing || $0.status == .uploading }
        let failedUpload = state.uploads.contains { $0.status == .failed && $0.error == .upload }
        let hasText = !controller.draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        // Selections go only with words, and only where the conversation takes them.
        let selectionsOk = state.selections.isEmpty || (hasText && state.canSelect)
        let canSend = writable && !state.busy && (hasText || ready) && !pendingUpload && !failedUpload && selectionsOk
        let room = max(1, (limits?.maxCount ?? 0) - state.uploads.count)

        VStack(spacing: 8) {
            ForEach(state.allowances, id: \.toolName) { a in
                HStack(spacing: 8) {
                    Image(systemName: "checkmark.shield").foregroundStyle(style.colors.success).accessibilityHidden(true)
                    Text(labels.allowanceBar(a.title?.isEmpty == false ? a.title! : a.toolName))
                        .font(style.fonts.footnote).foregroundStyle(style.colors.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button(labels.askEveryTime) { controller.revokeAllowance(a.toolName) }
                        .font(style.fonts.secondary.weight(.semibold))
                        .foregroundStyle(.tint)
                        .frame(minHeight: 44)
                }
                .padding(.horizontal, 4)
            }
            if !state.selections.isEmpty {
                ComposerSelectionsView(state: state, labels: labels, hasWords: hasText)
            }
            if !state.uploads.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(state.uploads) { UploadTile(upload: $0, labels: labels) }
                        }
                    }
                    if let limits {
                        Text(labels.photosLimit(limits.maxCount, Int(limits.maxBytes / (1024 * 1024))))
                            .font(style.fonts.footnote).foregroundStyle(style.colors.muted)
                    }
                }
                .padding(12)
                .background(RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous).fill(style.colors.composer))
            }
            HStack(alignment: .bottom, spacing: 8) {
                if let limits {
                    Button {
                        if GhuriCamera.available { sourceChoice = true } else { pickerShown = true }
                    } label: {
                        Image(systemName: "plus")
                            .font(.title3.weight(.medium))
                            .foregroundStyle(writable ? AnyShapeStyle(.tint) : AnyShapeStyle(style.colors.muted))
                            .frame(width: 44, height: 44)
                            .background(Circle().fill(style.colors.composer))
                    }
                    .disabled(!writable || state.uploads.count >= limits.maxCount)
                    .accessibilityLabel(labels.attachPhoto)
                    .confirmationDialog(labels.attachPhoto, isPresented: $sourceChoice) {
                        Button(screenWords.takePhoto) { cameraShown = true }
                        Button(screenWords.choosePhotos) { pickerShown = true }
                        Button(labels.cancel, role: .cancel) {}
                    }
                }
                HStack(alignment: .bottom, spacing: 4) {
                    TextField(placeholder, text: $controller.draft, axis: .vertical)
                        .font(style.fonts.body)
                        .lineLimit(1...6)
                        .focused(focused)
                        .disabled(!writable)
                        .padding(.leading, 14)
                        .padding(.vertical, 11)
                        .frame(minHeight: 44)
                        .accessibilityLabel(placeholder)
                        .accessibilityIdentifier(GhuriChatIdentifiers.composer)
                    if state.busy {
                        RoundButton(systemImage: "stop.fill", label: labels.stop, enabled: true) { controller.stop() }
                            .accessibilityIdentifier(GhuriChatIdentifiers.stop)
                    } else {
                        RoundButton(systemImage: "arrow.up", label: labels.send, enabled: canSend, quiet: !writable) {
                            // Sent: the keyboard goes, so the reply (and the app's tab bar) can be seen.
                            focused.wrappedValue = false
                            controller.sendDraft()
                        }
                            .accessibilityIdentifier(GhuriChatIdentifiers.send)
                    }
                }
                .padding(2)
                .background(Capsule().strokeBorder(style.colors.separator, lineWidth: 1).background(Capsule().fill(style.colors.background)))
            }
            Text(footer)
                .font(style.fonts.footnote)
                .foregroundStyle(style.colors.muted)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, 12)
        .padding(.top, 6)
        .padding(.bottom, 8)
        .background(style.colors.background)
        .photosPicker(isPresented: $pickerShown, selection: $picked, maxSelectionCount: room, matching: .images, photoLibrary: .shared())
        .onChange(of: picked) { items in
            guard !items.isEmpty else { return }
            picked = []
            Task {
                var photos: [GhuriPhoto] = []
                for item in items {
                    guard let data = try? await item.loadTransferable(type: Data.self) else { continue }
                    let type = item.supportedContentTypes.first { $0.conforms(to: .image) }
                    photos.append(GhuriPhoto(
                        data: data, name: "photo." + (type?.preferredFilenameExtension ?? "jpg"),
                        contentType: type?.preferredMIMEType ?? "image/jpeg"
                    ))
                }
                controller.addPhotos(photos)
            }
        }
        .fullScreenCover(isPresented: $cameraShown) {
            GhuriCamera { data in
                cameraShown = false
                if let data { controller.addPhotos([GhuriPhoto(data: data, name: "photo.jpg", contentType: "image/jpeg")]) }
            }
            .ignoresSafeArea()
        }
    }

    private var placeholder: String {
        if state.full { return labels.full.placeholder }
        if state.paused { return labels.pausedPlaceholder }
        return labels.placeholder
    }

    private var footer: String {
        if !state.pendingApprovals.isEmpty { return labels.newMessageCancels }
        if !state.allowances.isEmpty { return labels.footerAllowed }
        return labels.footer
    }
}

private struct RoundButton: View {
    let systemImage: String
    let label: String
    let enabled: Bool
    /// Nothing can be written here at all (full, paused, read-only): grey rather than a faint accent.
    var quiet = false
    let action: () -> Void
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.body.weight(.bold))
                .foregroundStyle(quiet ? style.colors.muted : style.onAccent(in: scheme))
                .frame(width: 36, height: 36)
                .background {
                    if quiet {
                        Circle().fill(style.colors.composer)
                    } else {
                        Circle().fill(.tint).opacity(enabled ? 1 : 0.3)
                    }
                }
                .frame(width: 44, height: 44)
                .contentShape(Circle())
        }
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

private struct UploadTile: View {
    let upload: GhuriUpload
    let labels: GhuriLabels
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let u = upload
        let failed = u.status == .failed
        let shape = RoundedRectangle(cornerRadius: style.photoRadius, style: .continuous)
        ZStack(alignment: .topTrailing) {
            Group {
                if failed {
                    Button { if u.error == .upload { controller.retryUpload(u.id) } } label: {
                        VStack(spacing: 4) {
                            if u.error == .upload { Image(systemName: "arrow.clockwise") }
                            Text(labels.photoProblem(u.error ?? .upload)).font(.caption2).multilineTextAlignment(.center)
                        }
                        .foregroundStyle(style.colors.danger)
                        .padding(4)
                        .frame(width: 72, height: 72)
                        .background(shape.fill(style.colors.dangerBackground))
                        .overlay(shape.strokeBorder(style.colors.dangerBorder))
                    }
                    .buttonStyle(.plain)
                    .disabled(u.error != .upload)
                    .accessibilityLabel(labels.photoProblem(u.error ?? .upload))
                    .accessibilityHint(u.error == .upload ? labels.retryPhoto : "")
                } else {
                    ZStack {
                        if let thumb = controller.thumbnails[u.id] {
                            Image(uiImage: thumb).resizable().scaledToFill()
                                .opacity(u.status == .ready ? 1 : 0.5)
                        } else {
                            shape.fill(style.colors.photoPlaceholder.opacity(u.status == .ready ? 1 : 0.5))
                        }
                        if u.status != .ready {
                            if u.status == .uploading && u.progress > 0 {
                                ProgressView(value: u.progress).progressViewStyle(.circular)
                            } else {
                                ProgressView()
                            }
                        }
                    }
                    .frame(width: 72, height: 72)
                    .clipShape(shape)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(u.name)
                }
            }
            .padding(.top, 8)
            .padding(.trailing, 8)
            if u.status == .ready || failed {
                Button { controller.removeUpload(u.id) } label: {
                    Image(systemName: "xmark")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(style.colors.background)
                        .frame(width: 22, height: 22)
                        .background(Circle().fill(style.colors.text.opacity(0.75)))
                        .frame(width: 44, height: 44, alignment: .topTrailing)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .offset(x: 6, y: -6)
                .accessibilityLabel(labels.removePhoto)
            }
        }
        .frame(width: 80, height: 80)
    }
}

/// The camera (UIImagePickerController), when the device has one and the app declared NSCameraUsageDescription.
struct GhuriCamera: UIViewControllerRepresentable {
    static var available: Bool {
        UIImagePickerController.isSourceTypeAvailable(.camera)
            && Bundle.main.object(forInfoDictionaryKey: "NSCameraUsageDescription") != nil
    }

    let onDone: (Data?) -> Void

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onDone: onDone) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let onDone: (Data?) -> Void
        init(onDone: @escaping (Data?) -> Void) { self.onDone = onDone }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            // The core scales it and drops its metadata before upload.
            onDone((info[.originalImage] as? UIImage)?.jpegData(compressionQuality: 0.9))
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { onDone(nil) }
    }
}
