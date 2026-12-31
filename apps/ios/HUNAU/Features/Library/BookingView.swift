import SwiftUI
import Combine
import QuartzCore

extension LibraryPageView {
    @ViewBuilder var rooms:some View {
        let buildings = Set(m.rooms.map { $0["firstLevelName"] }).sorted()
        let floors = Set(m.rooms.filter { $0["firstLevelName"] == m.building }.map { $0["secondLevelName"] }).sorted { floorNumber($0) < floorNumber($1) }
        if buildings.count > 1 {
            FilterOptions(title:"馆舍",keys:buildings,labels:[:],selection:Binding(get:{m.building},set:{ name in
                m.cancelRead();m.building = name
                m.floor = preferredFloor(m.rooms.filter { $0["firstLevelName"] == name }.map { $0["secondLevelName"] })
            }))
        }
        if !floors.isEmpty { FilterOptions(title:"楼层",keys:floors,labels:["":"全部"],selection:Binding(get:{m.floor},set:{m.cancelRead();m.floor = $0})) }
        let list = m.visible
        ForEach(list.indices,id:\.self) { i in
            let r = list[i]
            Button { m.open(r) } label:{
                HStack {
                    VStack(alignment:.leading,spacing:8) {
                        Text(r["thirdLevelName"]).font(.headline)
                        Text([r["firstLevelName"],r["secondLevelName"],r["statusName"],r["openTime"]].filter { !$0.isEmpty }.joined(separator:" · ")).foregroundStyle(.secondary)
                    }
                    Spacer()
                    if !r["capacity"].isEmpty { Text(r["capacity"]+" 座") }
                    Image(systemName:"chevron.right")
                }.padding().campusGlass()
            }.buttonStyle(.plain).disabled(m.writing)
        }
        if list.isEmpty && m.ready { empty("暂无阅览室") }
    }
    func dateLabel(_ key:String) -> String {
        guard let d = ISO8601DateFormatter().date(from:key+"T00:00:00+08:00") else { return "—" }
        var calendar = Calendar(identifier:.gregorian)
        calendar.timeZone = LibraryAPI.zone
        let day = calendar.component(.weekday,from:d)
        let title = calendar.isDateInToday(d) ? "今天" : calendar.isDateInTomorrow(d) ? "明天" : "周"+String(Array("日一二三四五六")[day-1])
        return title+" "+LibraryAPI.format(d,"M月d日")
    }
    @ViewBuilder var times:some View {
        if m.tab == .manual { Text(m.room.place).font(.headline) }
        VStack(alignment:.leading,spacing:10) {
            Text(m.tab == .quick ? "预约日期 · "+dateLabel(m.slot.day) : "预约日期").font(.headline)
            if m.tab == .manual {
                ScrollView(.horizontal,showsIndicators:false) {
                    HStack(spacing:8) {
                        ForEach(m.dates,id:\.self) { d in
                            let active = d == LibraryAPI.format(m.date)
                            Button(dateLabel(d)) {
                                if !active,let date = ISO8601DateFormatter().date(from:d+"T00:00:00+08:00") {
                                    m.date = date; m.refresh()
                                }
                            }.buttonStyle(.plain).padding(.horizontal,12).frame(minHeight:44)
                            .foregroundStyle(active ? Color.white : HUNAUColors.primary)
                            .background(active ? HUNAUColors.action : Color.primary.opacity(0.05),in:Capsule())
                            .accessibilityAddTraits(active ? .isSelected : [])
                        }
                    }
                }
            }
            if !m.hours.starts.isEmpty && (m.tab == .quick || m.slot.day == LibraryAPI.format(m.date)) {
                HStack {
                    CampusGlassButton(label:"开始\n"+m.slot.start,action:{endpoint = 0;draft = m.slot},enabled:m.ready)
                    Text("至")
                    CampusGlassButton(label:"结束\n"+m.slot.end,action:{endpoint = 1;draft = m.slot},enabled:m.ready)
                }.multilineTextAlignment(.center)
                Text("共 "+m.slot.durationLabel).font(.subheadline).foregroundStyle(HUNAUColors.action)
            } else if m.ready { Text("暂无时段") }
        }.padding(14).frame(maxWidth:.infinity,alignment:.leading).campusGlass()
        if m.tab == .quick {
            ForEach(0..<3,id:\.self) { i in
                let key = LibraryAPI.levels[i]
                let options = m.rooms.filter { r in
                    LibraryAPI.levels.prefix(i).allSatisfy { (m.filter[$0] ?? "").isEmpty || m.filter[$0] == r[$0] }
                }.map { $0[key] }.filter { !$0.isEmpty }
                FilterOptions(title:["馆舍","楼层","阅览室"][i],keys:[""]+Set(options).sorted { i == 1 ? floorNumber($0) < floorNumber($1) : $0 < $1 },labels:["":"不限"],
                    selection:Binding(get:{m.filter[key] ?? ""},set:{ v in
                        if !m.rooms.isEmpty { m.cancelRead() }
                        m.filter[key] = v
                        for next in LibraryAPI.levels.dropFirst(i+1) { m.filter[next] = "" }
                    }))
            }
        }
        if m.tab == .manual { CampusActionButton(label:"进入选座",action:m.enter,enabled:canEnter) }
    }
    var canEnter:Bool {
        m.ready && m.hours.starts.contains(m.slot.start) && m.hours.ends(m.slot.start).contains(m.slot.end)
    }
    var roomSummary:some View {
        VStack(alignment:.leading,spacing:8) {
            if m.tab == .quick { HStack(spacing:10) {
                VStack(alignment:.leading,spacing:2) {
                    Text("待确认").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
                    Text(m.selected+" 号").font(.title2.bold()).foregroundStyle(HUNAUColors.action)
                }
                Spacer(minLength:0)
                Button(action:m.match) {
                    HStack(spacing:6) {
                        Image(systemName:"arrow.clockwise")
                        Text("重新匹配")
                    }.font(.subheadline.weight(.medium)).foregroundStyle(HUNAUColors.primary)
                        .padding(.horizontal,14).frame(minHeight:48).campusGlass(radius:16)
                }.buttonStyle(CampusPressStyle(radius:16)).disabled(m.busy)
            }
            }
            HStack {
                Text(m.room[LibraryAPI.levels[0]]).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                Spacer(minLength:6)
                if !m.room[LibraryAPI.levels[1]].isEmpty {
                    Text(m.room[LibraryAPI.levels[1]]).font(.caption.bold())
                        .padding(.horizontal,10).padding(.vertical,4).campusGlass(radius:12)
                }
            }
            let name = m.room[LibraryAPI.levels[2]]
            Text(name.isEmpty ? "阅览室信息暂缺" : name).font(.title3.bold()).fixedSize(horizontal:false,vertical:true)
            Divider()
            ViewThatFits(in:.horizontal) {
                HStack(spacing:8) {
                    Text(dateLabel(m.slot.day)).font(.subheadline).fixedSize()
                    Spacer(minLength:0)
                    VStack(alignment:.trailing) { matchedTime }.fixedSize()
                }
                VStack(alignment:.leading,spacing:4) {
                    Text(dateLabel(m.slot.day)).font(.subheadline)
                    matchedTime
                }
            }
        }.padding(16).frame(maxWidth:.infinity,alignment:.leading).campusGlass()
    }
    @ViewBuilder var matchedTime:some View {
        Text(m.slot.start+" – "+m.slot.end).font(.headline.monospacedDigit())
        Text("共 "+m.slot.durationLabel).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
    }
    @ViewBuilder var selection:some View {
        roomSummary
        if m.tab == .manual,let grid = m.grid {
            if grid.valid { CampusRecordTabs(folders:["立体","平面","列表"],selected:Binding(get: { m.mode.rawValue }, set: { m.mode = LibraryMode(rawValue: $0) ?? .scene })) }
            let query = m.query.trimmingCharacters(in:.whitespacesAndNewlines)
            let matches = grid.seats.filter { query.isEmpty || $0.number.contains(query) }
            let hit = matches.first { $0.number == query } ?? (matches.count == 1 ? matches.first : nil)
            let canLocate = grid.valid && hit != nil && !query.isEmpty
            let locate: () -> Void = {
                guard canLocate,let hit else { return }
                searchingSeat = false
                m.focus = hit.number
                if m.mode == .list { m.mode = .scene }
            }
            HStack(alignment:.center,spacing:10) {
                CampusTextField(text:$m.query,label:"寻找座位号")
                    .fixedSize(horizontal:false,vertical:true).focused($searchingSeat)
                    .submitLabel(.search).onSubmit(locate)
                CampusIconAction(label:"查找座位",action:locate,enabled:canLocate) {
                    Image(systemName:"magnifyingglass").font(.system(size:20,weight:.medium))
                }.padding(4).campusGlass(radius:28)
            }
            if matches.isEmpty { empty("暂无座位") }
            if m.mode == .list {
                ForEach(matches.indices,id:\.self) { i in
                    let c = matches[i]
                    CampusGlassButton(label:c.number+" 号 · "+(c.available ? "可预约" : c.label),action:{
                        m.selected = c.number; m.focus = c.number
                    },enabled:c.available,checked:c.number == m.selected)
                }
            }
        }
    }
}
