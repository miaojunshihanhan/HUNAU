import Foundation

nonisolated public enum CampusError: Error, LocalizedError, Equatable, Sendable {
    case sessionExpired
    case loginProblem(reason: String, code: String?)
    case serviceHTTP(status: Int)
    case invalidURL
    case invalidResponse
    case redirectLimit
    case disallowedRedirect
    case network(reason: String)
    case decoding(reason: String)
    case storage(reason: String)
    case unsupportedAuthentication(reason: String)

    public var errorDescription: String? {
        switch self {
        case .sessionExpired:
            return "认证会话已失效，请重新登录"
        case let .loginProblem(reason, code):
            return code.map { "\(reason)（\($0)）" } ?? reason
        case let .serviceHTTP(status):
            return "服务请求失败（HTTP \(status)）"
        case .invalidURL:
            return "请求地址无效"
        case .invalidResponse:
            return "服务响应格式异常"
        case .redirectLimit:
            return "认证跳转次数过多，请重新登录"
        case .disallowedRedirect:
            return "服务跳转到不受支持的地址"
        case let .network(reason):
            return reason
        case let .decoding(reason):
            return reason
        case let .storage(reason):
            return reason
        case let .unsupportedAuthentication(reason):
            return reason
        }
    }

    public var isTransientReadFailure: Bool {
        switch self {
        case .network, .serviceHTTP(status: 408), .serviceHTTP(status: 500),
             .serviceHTTP(status: 502), .serviceHTTP(status: 503), .serviceHTTP(status: 504):
            return true
        default:
            return false
        }
    }
}

nonisolated enum RequestFailure {
    case transient, authentication, rejected, invalidData, unconfirmed
}

nonisolated extension CampusError {
    func requestFailure(write: Bool = false) -> RequestFailure {
        switch self {
        case .loginProblem, .sessionExpired, .unsupportedAuthentication: return .authentication
        case .serviceHTTP(let status) where (400..<500).contains(status) && status != 408: return .rejected
        default:
            if write { return .unconfirmed }
            return isTransientReadFailure ? .transient : .invalidData
        }
    }
}
