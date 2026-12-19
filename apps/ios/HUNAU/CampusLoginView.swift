import SwiftUI

struct CampusLoginView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    @State private var account = ""
    @State private var password = ""
    @State private var passwordVisible = false
    @State private var busy = false

    private var canSubmit: Bool {
        !busy && !account.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !password.isEmpty
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                CampusHeader(title: "校园账号登录")
                    .padding(.top, 16)

                CampusTextField(text: $account, label: "学号", enabled: !busy)

                ZStack(alignment: .trailing) {
                    CampusTextField(text: $password, label: "密码", enabled: !busy, secure: !passwordVisible)
                    Button {
                        passwordVisible.toggle()
                    } label: {
                        Image(passwordVisible ? "eye_off" : "eye")
                            .resizable()
                            .renderingMode(.template)
                            .scaledToFit()
                            .frame(width: 24, height: 24)
                            .foregroundStyle(HUNAUColors.onSurfaceVariant)
                            .frame(width: 48, height: 48)
                    }
                    .disabled(busy)
                    .accessibilityLabel(passwordVisible ? "隐藏密码" : "显示密码")
                    .padding(.trailing, 4)
                }

                CampusActionButton(
                    label: busy ? "正在登录" : "登录校园账号",
                    action: submit,
                    enabled: canSubmit
                )

                Text("使用学校统一身份认证")
                    .font(HUNAUTypography.bodySmall)
                    .foregroundStyle(HUNAUColors.onSurfaceVariant)
                    .padding(.top, 4)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 24)
        }
        .scrollDismissesKeyboard(.interactively)
        .hunauBackground()
    }

    private func submit() {
        guard canSubmit else { return }
        busy = true
        passwordVisible = false
        let submittedAccount = account.trimmingCharacters(in: .whitespacesAndNewlines)
        let submittedPassword = password
        Task { @MainActor in
            await environment.signIn(account: submittedAccount, password: submittedPassword)
            password = ""
            busy = false
        }
    }
}
