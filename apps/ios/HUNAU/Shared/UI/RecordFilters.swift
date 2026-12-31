import SwiftUI

extension View {
    // iOS 16.0–16.3 沿用系统背景，保留居中的玻璃面板。
    @ViewBuilder
    fileprivate func filterPresentationBackground() -> some View {
        if #available(iOS 16.4, *) {
            self.presentationBackground(.clear)
        } else {
            self
        }
    }

    func recordEmpty(_ visible: Bool, _ icon: String, _ title: String) -> some View {
        overlay {
            if visible {
                VStack(spacing: 12) {
                    Image(systemName: icon).font(.system(size: 48)).foregroundStyle(HUNAUColors.primary)
                        .accessibilityHidden(true)
                    Text(title).font(.headline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                }.allowsHitTesting(false)
            }
        }
    }
}

struct RecordFilter<Value: Equatable, Fields: View>: View {
    let title: String
    let current: Value
    let defaults: Value
    let apply: (Value) -> Void
    @ViewBuilder let fields: (Binding<Value>) -> Fields
    @State private var draft: Value?

    var body: some View {
        Button { withTransaction(Transaction(animation: nil)) { draft = current } } label: {
            Image(systemName: current == defaults ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
                .font(.title2).frame(width: 44, height: 44)
        }
        .accessibilityLabel(title)
        .accessibilityValue(current == defaults ? "默认" : "已筛选")
        .fullScreenCover(isPresented: Binding(get: { draft != nil }, set: { if !$0 { draft = nil } })) {
            ZStack {
                Color.black.opacity(0.28).ignoresSafeArea().onTapGesture { draft = nil }
                VStack(spacing: 16) {
                    HStack {
                        Text(title).font(.title2.bold())
                        Spacer()
                        Button { draft = nil } label: {
                            Image(systemName: "xmark").frame(width: 44, height: 44)
                        }.accessibilityLabel("关闭")
                    }
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            fields(Binding(get: { draft ?? current }, set: { draft = $0 }))
                        }.textFieldStyle(.roundedBorder)
                    }.scrollDismissesKeyboard(.interactively)
                    HStack {
                        Button("重置") { draft = defaults }
                        Spacer()
                        Button("应用筛选") {
                            if let draft { apply(draft) }
                            draft = nil
                        }.buttonStyle(.borderedProminent)
                    }.controlSize(.large)
                }
                .padding(20).frame(maxWidth: 420, maxHeight: 540)
                .campusGlass().padding(20)
            }.filterPresentationBackground()
        }
    }
}

struct FilterOptions: View {
    let title: String
    let keys: [String]
    let labels: [String: String]
    @Binding var selection: String

    var body: some View {
        Section(title) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96))], spacing: 8) {
                ForEach(keys, id: \.self) { key in
                    Button { selection = key } label: {
                        Text(labels[key] ?? key).font(.body)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .foregroundStyle(selection == key ? Color.white : HUNAUColors.onSurface)
                            .background(selection == key ? HUNAUColors.action : Color.secondary.opacity(0.12),
                                        in: RoundedRectangle(cornerRadius: 12))
                    }.buttonStyle(.plain)
                    .accessibilityAddTraits(selection == key ? .isSelected : [])
                }
            }
        }
    }
}
