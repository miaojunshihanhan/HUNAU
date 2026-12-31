import SwiftUI
import Combine
import QuartzCore

struct SlotEditor:View {
    @State var slot:LibrarySlot
    let initial:Int
    let hours:LibraryHours
    let date:String
    let cancel:() -> Void
    let apply:(LibrarySlot) -> Void
    @State private var endpoint = 0
    @State private var hour = ""
    @State private var expired = false
    @State private var preferredLength = 0
    @FocusState private var typing:Bool
    private var time:String { endpoint == 0 ? slot.start : slot.end }
    private var error:String {
        guard let h = Int(hour),(0...23).contains(h) else { return "请输入 00–23 的小时" }
        if expired || slot.expired { return "开始时间已过，请重新选择" }
        if !hours.starts.contains(slot.start) { return "开始时间不在可预约时段内" }
        if slot.end <= slot.start { return "结束时间须晚于开始时间" }
        return hours.ends(slot.start).contains(slot.end) ? "" : "请检查开放时间、预约时长和暂停时段"
    }
    private func select(_ index:Int) {
        typing = false
        endpoint = index
        hour = String((index == 0 ? slot.start : slot.end).prefix(2))
    }
    private func update(_ next:String) {
        if endpoint == 1 {
            slot.end = next
            if hours.ends(slot.start).contains(next) {
                preferredLength = LibrarySlot.minutes(next)-LibrarySlot.minutes(slot.start)
            }
            return
        }
        // 键盘逐位输入时保留原始时长，跳过无效中间值。
        let length = preferredLength
        slot.start = next
        expired = false
        guard hours.times.contains(next) else { return }
        let valid = hours.ends(next)
        if let target = slot.target(length),valid.contains(target) { slot.end = target }
        else if let first = valid.first { slot.end = first }
    }
    private func step(_ isHour:Bool,_ delta:Int) {
        typing = false
        let h = Int(time.prefix(2)) ?? 0
        hour = String(format:"%02d",isHour ? (h+delta+24)%24 : h)
        update(hour + (isHour ? String(time.suffix(3)) : time.hasSuffix("00") ? ":30" : ":00"))
    }
    private func arrow(_ isHour:Bool,_ delta:Int) -> some View {
        Button { step(isHour,delta) } label:{
            Image(systemName:delta > 0 ? "chevron.up" : "chevron.down").frame(width:64,height:44)
        }.accessibilityLabel((delta > 0 ? "增加" : "减少")+(isHour ? "小时" : "分钟"))
    }
    private func digit(_ isHour:Bool) -> some View {
        VStack(spacing:0) {
            arrow(isHour,1)
            Group {
                if isHour {
                    TextField("时",text:Binding(get:{hour},set:{ input in
                        guard input.count <= 2,input.allSatisfy({ $0.isASCII && $0.isNumber }) else { return }
                        hour = input
                        if let h = Int(input),(0...23).contains(h) {
                            update(String(format:"%02d",h)+String(time.suffix(3)))
                        }
                    })).keyboardType(.numberPad).focused($typing).multilineTextAlignment(.center)
                        .onChange(of:typing) { active in
                            if !active && hour.count == 1 { hour = "0"+hour }
                        }
                } else { Text(String(time.suffix(2))) }
            }.font(.title.monospacedDigit()).frame(width:80,height:56).campusGlass(radius:14)
            arrow(isHour,-1)
        }
    }
    private var editor:some View {
        VStack(spacing:8) {
            Text(date+(error.isEmpty ? " · 共 "+slot.durationLabel : "")).font(.subheadline)
            CampusRecordTabs(folders:["开始 "+slot.start,"结束 "+slot.end],selected:Binding(get:{endpoint},set:select))
            HStack { digit(true); Text(":").font(.title); digit(false) }
            LazyVGrid(columns:[GridItem(.adaptive(minimum:74),spacing:6)],spacing:6) {
                ForEach([30,60,120,180,240],id:\.self) { length in
                    let target = slot.target(length) ?? ""
                    let allowed = !slot.expired && hours.times.contains(slot.start) && hours.ends(slot.start).contains(target) && (0...23).contains(Int(hour) ?? -1)
                    let chosen = allowed && slot.end == target
                    Button {
                        typing = false
                        preferredLength = length
                        slot.end = target
                        if endpoint == 1 { hour = String(target.prefix(2)) }
                    } label:{
                        Text(length == 30 ? "半小时" : "\(length/60)小时").font(.subheadline)
                            .frame(maxWidth:.infinity,minHeight:44)
                            .foregroundStyle(chosen ? Color.white : HUNAUColors.primary)
                            .background(chosen ? HUNAUColors.action : Color.clear,in:Capsule())
                            .campusGlass(radius:22)
                    }.buttonStyle(.plain).disabled(!allowed).opacity(allowed ? 1 : 0.38)
                }
            }
            if !error.isEmpty { Text(error).font(.caption).foregroundStyle(.red) }
        }
    }
    var body:some View {
        CampusDialogCard {
            VStack {
                Text("预约时段").font(.headline)
                ViewThatFits(in:.vertical) {
                    editor.fixedSize(horizontal:false,vertical:true)
                    ScrollView { editor }.scrollDismissesKeyboard(.interactively)
                }
                HStack {
                    Button("取消",action:cancel)
                    Spacer()
                    Button("确定") {
                        if slot.expired { expired = true } else { apply(slot) }
                    }.disabled(!error.isEmpty)
                }.frame(minHeight:44)
            }
        }.onAppear {
            preferredLength = LibrarySlot.minutes(slot.end)-LibrarySlot.minutes(slot.start)
            select(initial)
        }
    }
}
