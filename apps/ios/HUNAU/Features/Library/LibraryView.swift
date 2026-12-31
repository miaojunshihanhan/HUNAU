import SwiftUI
import Combine
import QuartzCore

struct LibraryView: View {
    @StateObject private var m:LibraryModel
    init(client:ServiceClient) { _m = StateObject(wrappedValue:LibraryModel(client)) }

    var body:some View {
        LibraryPageView(m:m,page:LibraryPage(tab:m.tab,stage:m.stage,history:m.history != nil))
            .onAppear { if m.slot.day.isEmpty && !m.busy && m.stage == .home && m.history == nil { m.refresh() } }
    }
}

struct LibraryPageView:View {
    @ObservedObject var m:LibraryModel
    let page:LibraryPage
    @State var full = false
    @State var modelFraction:CGFloat = 0.36
    @FocusState var searchingSeat:Bool
    @State var endpoint = 0
    @State var draft:LibrarySlot?
    @Environment(\.isPushedService) private var pushed
    @Environment(\.accessibilityReduceMotion) private var reduced
    private var inside:Bool { page != .home }
    private var blocked:Bool { m.writing || draft != nil || m.prompt != nil }
    private func back() {
        guard !blocked else { return }
        searchingSeat = false
        m.close()
    }
    private var backButton:some View {
        Button(action:back) {
            Image(systemName:"chevron.backward").font(.body.weight(.semibold))
        }.accessibilityLabel("返回").disabled(blocked)
    }
    @ViewBuilder private var actions:some View {
        if page == .home {
            CampusIconAction(label:"预约记录",action:{m.records()},enabled:!m.busy) {
                Image(systemName:"clock.arrow.circlepath").font(.title3)
            }
        }
        CampusRefreshAction(label:"刷新",enabled:!m.busy,action:m.refresh)
    }

    var body:some View {
        GeometryReader { geo in
            let h = geo.size.height
            let fraction:CGFloat = h < 420 ? 0.18 : modelFraction
            VStack(spacing:6) {
                if !full && !pushed {
                    HStack(spacing:0) {
                        if inside { backButton.frame(width:44,height:44) }
                        Text(page.title).font(.title2.bold())
                        Spacer()
                        actions
                    }
                }
                LibrarySeatView(map:page.showsRoom ? m.grid : nil,room:page.showsRoom ? m.room.place : "",
                                floor:m.tab == .manual ? m.floor : "",live:page.isResult,
                                flat:page.isResult && m.mode == .flat,threeD:page.isResult && m.mode == .scene,
                                selected:page.isResult ? m.selected : "",focus:page.isResult ? m.focus : "",full:$full) { n in
                    if page == .seats && !m.busy { m.selected = n }
                }
                .frame(height:full ? h : min(h*fraction,max(44,h-205)))
                .clipShape(RoundedRectangle(cornerRadius:20,style:.continuous))
                .campusGlass(radius:20)
                if !full {
                    if page == .home || page == .time {
                        CampusRecordTabs(folders:["快速预约","座位预约","馆藏查询"],
                            selected:Binding(get:{m.tab.rawValue},set:m.changeTab),enabled:!m.writing)
                    }
                    progress
                    ScrollView {
                        LazyVStack(alignment:.leading,spacing:12) {
                            if page == .history {
                                let history = m.history ?? []
                                records(history,false)
                                if history.isEmpty && m.ready { empty("暂无预约") }
                                if !m.cursor.isEmpty { CampusGlassButton(label:"加载更多",action:{m.records(true)},enabled:!m.busy) }
                            } else if m.tab == .catalog { catalog }
                            else {
                                if page == .home { records(m.current,true) }
                                if page.isResult { selection }
                                else if m.tab == .manual && page == .home { rooms }
                                else { times }
                            }
                        }
                    }.id("\(m.tab)-\(page)").scrollDismissesKeyboard(.interactively)
                    .safeAreaInset(edge:.bottom,spacing:0) {
                        if m.tab == .quick && page == .home {
                            CampusActionButton(label:"快速匹配",action:m.match,enabled:canEnter).padding(.vertical,8)
                        } else if page.isResult {
                            CampusActionButton(label:m.selected.isEmpty ? "请选择座位" : "确认预约 · "+m.selected+" 号",action:{
                                m.ask(m.room,m.selected,m.slot,m.tab == .quick)
                            },enabled:m.ready && !m.selected.isEmpty)
                            .padding(.vertical,8)
                        }
                    }
                }
            }
            .animation(reduced ? nil : .easeInOut(duration:0.35),value:full)
        }
        .task(id:page.isResult) {
            // 只插值模型高度，列表随布局移动，避免新旧列表同时淡入淡出产生重影。
            let target:CGFloat = page.isResult ? 0.59 : 0.36
            let from = modelFraction
            guard !reduced,from != target else { modelFraction = target; return }
            let start = CACurrentMediaTime()
            let clock = LibraryDisplayClock()
            defer { clock.stop() }
            for await now in clock.ticks(60) {
                guard !Task.isCancelled else { return }
                let t = CGFloat(min(1,max(0,(now-start)/0.45)))
                modelFraction = from+(target-from)*t*t*(3-2*t)
                if t >= 1 { break }
            }
        }
        .padding(.horizontal,16)
        .hunauBackground()
        .toolbarBackground(.hidden,for:.navigationBar)
        .navigationTitle(page.title)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(inside || full || m.writing)
        .toolbar {
            if pushed && inside && !full {
                ToolbarItem(placement:.navigationBarLeading) { backButton }
            }
            if pushed && !full {
                ToolbarItem(placement:.navigationBarTrailing) {
                    HStack(spacing:0) { actions }.disabled(draft != nil || m.prompt != nil)
                }
            }
        }
        .overlay(alignment:.leading) {
            // 只在页内步骤占用左侧留白，模型上的拖动仍用于旋转，首页保留系统侧滑。
            if inside && !full && !blocked {
                Color.clear.frame(width:16).contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance:12).onEnded { drag in
                        if drag.translation.width > 64 && drag.translation.width > abs(drag.translation.height) { back() }
                    })
            }
        }
        .overlay { modal }
        .onChange(of: m.errorText) { text in
            if !text.isEmpty && m.feedback?.message != text { m.feedback = CampusFeedback(text,.failure) }
        }
        .campusFeedback($m.feedback,alignment:.top)
    }
    @ViewBuilder private var progress:some View {
        if m.busy { ProgressView() }

    }
    private func bookingDetails(_ info:BookingSummary) -> some View {
        let t = info.slot
        return VStack(alignment:.leading,spacing:8) {
            Text(info.number.isEmpty ? "座号暂缺" : info.number+" 号")
                .font(.title.bold()).foregroundStyle(info.cancelling ? HUNAUColors.onSurface : HUNAUColors.action)
            Text(info.place.isEmpty ? "阅览室信息暂缺" : info.place).font(.headline)
            Divider().padding(.vertical,4)
            Text("预约日期").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
            Text(t.day.isEmpty ? "日期暂缺" : t.day).font(.body.monospacedDigit())
            Text("预约时段").font(.caption).foregroundStyle(HUNAUColors.onSurfaceVariant)
            let range = (t.start.isEmpty ? "—" : t.start)+" – "+(t.end.isEmpty ? "—" : t.end)
            let duration = !t.start.isEmpty && t.end > t.start ? "共 "+t.durationLabel : ""
            ViewThatFits(in:.horizontal) {
                HStack(spacing:12) {
                    Text(range).font(.headline.monospacedDigit())
                    Text(duration).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                }.fixedSize(horizontal:true,vertical:false)
                VStack(alignment:.leading) {
                    Text(range).font(.headline.monospacedDigit())
                    Text(duration).font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant)
                }
            }
            if info.cancelling {
                Text("取消后将释放该座位，重新预约时可能已被占用。")
                    .font(.subheadline).foregroundStyle(HUNAUColors.onSurfaceVariant).padding(.top,6)
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    @ViewBuilder private var modal:some View {
        if let p = m.prompt {
            ZStack {
                Color.black.opacity(0.18).ignoresSafeArea().onTapGesture { m.prompt = nil }
                CampusDialogCard {
                    VStack(spacing:16) {
                        Text(p.detail == nil ? p.title : "馆藏详情").font(.headline)
                        if let info = p.booking {
                            ViewThatFits(in:.vertical) {
                                bookingDetails(info).fixedSize(horizontal:false,vertical:true)
                                ScrollView { bookingDetails(info) }
                            }
                            HStack(spacing:16) {
                                Button(info.cancelling ? "保留预约" : "返回修改") { m.prompt = nil }
                                Spacer(minLength:0)
                                let confirm:() -> Void = { m.prompt = nil; p.confirm?() }
                                if info.cancelling {
                                    CampusActionButton(label:"确认取消",action:confirm,enabled:!m.busy,destructive:true)
                                        .fixedSize(horizontal:true,vertical:false)
                                } else {
                                    Button("确认预约",action:confirm).font(.headline).tint(HUNAUColors.action)
                                }
                            }.frame(minHeight:44)
                        } else {
                        ScrollView {
                            if let detail = p.detail {
                                bookDetails(p.title,detail).textSelection(.enabled)
                            } else { Text(p.text).frame(maxWidth:.infinity,alignment:.leading).textSelection(.enabled) }
                        }
                            .frame(maxHeight:340)
                        HStack {
                            if p.confirm != nil { Button("取消") { m.prompt = nil } }
                            Spacer()
                            Button(p.confirm == nil ? "关闭" : p.title) { m.prompt = nil; p.confirm?() }
                        }
                        }
                    }
                }.padding()
            }
        } else if let value = draft {
            ZStack {
                Color.black.opacity(0.18).ignoresSafeArea().onTapGesture { draft = nil }
                SlotEditor(slot:value,initial:endpoint,hours:m.hours,date:dateLabel(value.day),cancel:{ draft = nil }) { updated in
                    m.selected = ""; m.focus = ""; m.query = ""; m.mode = .scene
                    m.slot = updated; draft = nil
                }
            }
        }
    }
    func empty(_ text:String) -> some View {
        Color.clear.frame(height:180).recordEmpty(true,"books.vertical",text)
    }
}
