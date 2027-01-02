import SwiftUI

extension LibraryPageView {
    func records(_ rows:[LibraryItem],_ active:Bool) -> some View {
        ForEach(rows.indices,id:\.self) { i in
            let r = rows[i]
            let status = r["status"]
            let labels = ["0":"待签到","1":"使用中","2":"已退座","3":"暂离","5":"弹性签到","7":"已结束"]
            let date = Date(timeIntervalSince1970:(Double(r["startTime"]) ?? 0)/1000)
            VStack(alignment:.leading,spacing:10) {
                Text(r.place).font(.headline)
                Text("座位 "+r["seatNum"]+" · "+(labels[status] ?? "其他")).foregroundStyle(HUNAUColors.primary)
                Text(LibraryAPI.format(date,"yyyy-MM-dd  HH:mm")+"–"+LibraryAPI.clock(r["endTime"]))
                if active && status == "0" {
                    HStack(spacing:10) {
                        CampusActionButton(label:"取消预约",action:{ m.action(r,"cancel","取消预约") },
                                           enabled:m.ready,destructive:true)
                        CampusActionButton(label:"签到",action:{ m.action(r,"sign","签到") },enabled:m.ready)
                    }
                } else if active && ["1","3","5"].contains(status) {
                    Button("退座") { m.action(r,"signback","退座") }
                        .disabled(!m.ready).buttonStyle(.bordered)
                }
            }.frame(maxWidth:.infinity,alignment:.leading).padding().campusGlass()
        }
    }
}
