import SwiftUI
import Combine
import UIKit
import SwiftSoup
import OSLog

nonisolated extension ServiceClient {
    func cardHome() async throws -> CampusPage {
        let loader = CampusPageLoader(session: session, transport: transport, cachePolicy: .reloadIgnoringLocalCacheData)
        let cached = await session.home
        var entry = cached
        if entry == nil {
            let uid = try await self.uid()
            let app = "5f1cdbd2506748a8a1d7cbe737e40d32"
            let target = "http://fin-serv.hunau.edu.cn/homecx/openCXOAuthPage?urltype=1&appId=\(app)&appKey=8VT2Ov83Vv12M8ZC&uid=\(uid)&fidEnc=a915b52ee0aa18ad&mappId=4556968&formid=null"
            entry = URL(string: "https://auth.chaoxing.com/connect/oauth2/authorize?appid=\(app)&redirect_uri=\(target.queryValue)&response_type=code&scope=snsapi_base&state=128516")
        }
        guard let entry else { throw CampusError.invalidURL }
        let home = try await loader.page(start: entry)
        guard home.url.host == CampusEndpoint.cardHost, home.url.parameter("openid")?.isEmpty == false else {
            throw CampusError.sessionExpired
        }
        return home
    }

}
