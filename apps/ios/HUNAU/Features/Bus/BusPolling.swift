import SwiftUI

extension BusView {
    func poll() async {
        var request = URLRequest(url: URL(string: "https://bus.jingzhixx.com/index.php/api/device/busGps")!, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.httpShouldHandleCookies = false
        while !Task.isCancelled {
            fetching = true
            let started = Date()
            do {
                let (data,response) = try await URLSession.shared.data(for: request)
                try Task.checkCancellation()
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw CampusError.invalidResponse }
                fleet = try Shuttle.decode(data, old: fleet ?? [])
                failed = false
            } catch {
                if Task.isCancelled { return }
                let now = Date()
                fleet = fleet?.filter { $0.expiresAt > now }.map { $0.hold(now) }
                failed = true
            }
            fetching = false
            // 只为手动请求保留最短反馈时间，轮询不弹出进度圈。
            if refreshing {
                let remaining = max(0, 0.55 - Date().timeIntervalSince(started))
                try? await Task.sleep(for: .seconds(remaining))
                if Task.isCancelled { return }
                refreshing = false
            }
            try? await Task.sleep(for: .seconds(failed ? 15 : 3))
        }
    }
}
