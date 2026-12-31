import SwiftUI
import Combine
import Foundation

@MainActor final class RepairModel: ObservableObject {
    @Published var api: RepairAPI
    @Published var folder = RepairFolder.active
    @Published var orders = [RepairOrder]()
    @Published var more = false
    @Published var loaded = false
    @Published var form: RepairForm?
    @Published var detail: RepairDetail?
    @Published var dirty = false
    @Published var uncertain = false
    @Published var busy = false
    @Published var errorText = ""
    @Published var notice = ""
    @Published var week = [Date]()
    @Published var days = [Date:RepairSchedule]()
    @Published var failed = Set<Date>()
    @Published var schedule: RepairSchedule?
    @Published var showValidation = false
    @Published var choosing: RepairField?
    private var loadingWeek: Task<Void,Never>?
    private var page = 0

    init(client: ServiceClient) { api = RepairAPI(client: client) }

    func run(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        errorText = ""
        notice = ""
        Task {
            defer { busy = false }
            do { try await operation() }
            catch is CancellationError {}
            catch { errorText = error.localizedDescription }
        }
    }

    private func write(_ operation: () async throws -> Void) async throws {
        guard !uncertain else { throw ServiceMessage("请返回列表刷新确认") }
        do { try await operation() }
        catch let rejection as ServiceMessage { throw rejection }
        catch {
            uncertain = true
            throw ServiceMessage("操作结果未知，请返回列表刷新确认，避免重复提交")
        }
    }

    func refresh(_ target: RepairFolder, append: Bool = false) {
        run { try await self.fetch(target, append: append) }
    }
    private func fetch(_ target: RepairFolder, append: Bool = false) async throws {
        if !append {
            folder = target
            page = 0
            more = false
            loaded = false
            orders = []
        }
        let next = page + 1
        let (active, rows) = try await api.read { active in (active, try await active.orders(target, page: next)) }
        api = active
        var seen = Set(orders.map(\.id))
        let fresh = rows.filter { seen.insert($0.id).inserted }
        orders += fresh
        more = rows.count == 10 && !fresh.isEmpty
        page = next
        loaded = true
    }
    func open(_ item: RepairOrder) {
        if folder == .draft {
            guard let catalog = item.catalog else { errorText = "未能识别草稿类型"; return }
            edit(catalog, draft: item)
        } else {
            run {
                let (active, result) = try await self.api.read { active in (active, try await active.detail(item)) }
                self.api = active
                self.detail = result
            }
        }
    }
    func edit(_ catalog: RepairCatalog, draft: RepairOrder? = nil) {
        run {
            let (active, result) = try await self.api.read { active in (active, try await active.form(catalog, draft:draft)) }
            self.api = active
            self.form = result
            if result.weekly { self.loadWeek() }
        }
    }
    func change(_ field: RepairField, _ value: Any) {
        form?.change(field,value)
        dirty = true
    }
    func close() {
        let reload = uncertain
        loadingWeek?.cancel()
        form = nil
        detail = nil
        choosing = nil
        uncertain = false
        dirty = false
        showValidation = false
        errorText = ""
        days = [:]
        failed = []
        week = []
        schedule = nil
        if reload { refresh(folder) }
    }
    func loadWeek(refresh: Bool = false, first: Date? = nil) {
        guard let current = form else { return }
        loadingWeek?.cancel()
        week = Date.repairWeek()
        if refresh {
            days = [:]
            failed = []
            form?.values["yyrq"] = ""
            form?.values["yywxsj"] = ""
            schedule = nil
        }
        if let first { days[first] = nil; failed.remove(first) }
        let queue = [first].compactMap { $0 } + week.filter { $0 != first }
        loadingWeek = Task {
            for day in queue where !day.repairWeekend && days[day] == nil {
                if Task.isCancelled { return }
                do {
                    let result = try await api.read { try await $0.schedule(current,day:day) }
                    try Task.checkCancellation()
                    days[day] = result
                    failed.remove(day)
                } catch {
                    if Task.isCancelled { return }
                    failed.insert(day)
                }
                try? await Task.sleep(for: .milliseconds(150))
            }
        }
    }
    func pick(_ field: RepairField, day: Date) {
        guard let form else { return }
        if field.id == "yyrq" && form.weekly {
            guard !day.repairWeekend else { return }
            guard let cached = days[day], cached.message.isEmpty, Date().timeIntervalSince(cached.fetched) <= 60 else {
                loadWeek(first: day)
                return
            }
            change(field, day.milliseconds)
            schedule = cached
        } else {
            change(field, day.milliseconds)
            if field.id == "yyrq" && form.hasSchedule {
                schedule = nil
                run {
                    let result = try await self.api.read { try await $0.schedule(form,day:day) }
                    self.schedule = result
                    self.errorText = result.message
                }
            } else {
                choosing = form.fields.first { $0.slot && $0.parent == field.id && !$0.hidden && !$0.readonly }
            }
        }
    }
    func submit(saving: Bool) {
        guard let form, !busy, !uncertain else { return }
        showValidation = !saving
        if !saving, let bad = form.fields.first(where: form.invalid) { errorText = "请检查" + bad.label; return }
        run {
            if !saving && (form.weekly || (form.hasSchedule && !form.values.display("yyrq").isEmpty)) {
                guard let day = SchoolDate.parse(form.values.display("yyrq")) else { throw ServiceMessage("请选择预约日期") }
                if form.weekly && (day.repairWeekend || !Date.repairWeek().contains(day)) { throw ServiceMessage("请选择可预约的工作日") }
                let selected = form.values.ref("yywxsj")
                guard !selected.isEmpty else { throw ServiceMessage("请选择预约时段") }
                let latest = try await self.api.read { try await $0.schedule(form,day:day) }
                self.days[day] = latest
                self.schedule = latest
                guard latest.accepts(selected) else {
                    self.form?.values["yywxsj"] = ""
                    throw ServiceMessage(latest.message.or("所选时段已满，请重新选择"))
                }
            }
            let params = try form.params(saving:saving)
            try await self.write { try await self.api.execute(params) }
            self.close()
            self.notice = saving ? "已保存草稿" : "已提交报修"
            try await self.fetch(saving ? .draft : .active)
        }
    }
    func act(_ id: String) {
        guard let detail, let action = detail.actions.first(where: { $0.field("id") == id }) else { return }
        run {
            let params = detail.order.params(action, name:self.api.name, account:self.api.client.session.account)
            try await self.write { try await self.api.execute(params) }
            self.close()
            self.notice = "工单已更新"
            try await self.fetch(self.folder)
        }
    }
    func upload(_ field: RepairField, load: @escaping @MainActor () async throws -> ServiceFile) {
        guard let form else { return }
        run {
            let image = try await load()
            try await self.write {
                let file = try await self.api.upload(form, field:field.id, file:image)
                var files = form.files[field.id] ?? []
                files.append(file)
                self.form?.files[field.id] = files
                self.change(field,files.count)
            }
        }
    }
    func delete(_ field: RepairField, id: String) {
        guard let files = form?.files[field.id], !id.isEmpty else { return }
        run {
            try await self.write { try await self.api.delete(id) }
            let updated = files.filter { $0.field("id","file_id") != id }
            self.form?.files[field.id] = updated
            self.change(field,updated.count)
        }
    }
}

struct RepairView: View {
    @StateObject private var model: RepairModel
    @State private var creating = false
    @State private var leaving = false
    init(client: ServiceClient) { _model = StateObject(wrappedValue: RepairModel(client: client)) }
    private var child: Bool { model.detail != nil || model.form != nil }
    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                CampusHeader(title: "后勤报修")
                CampusRecordTabs(folders: RepairFolder.allCases.map(\.rawValue), selected: Binding(get: {
                    RepairFolder.allCases.firstIndex(of: model.folder) ?? 0
                }, set: { model.refresh(RepairFolder.allCases[$0]) }))
                feedback
                ForEach(model.orders) { order in
                    Button { model.open(order) } label: {
                        ServiceSection(title: order.catalog?.title ?? order.raw.display("service_catalog")) {
                            Text(order.status).foregroundStyle(HUNAUColors.primary)
                            Text(order.title)
                            Text(SchoolDate.display(order.raw.display("start_time","create_time"))).font(.footnote)
                        }
                    }.buttonStyle(.plain)
                }
                if model.more { Button("加载更多") { model.refresh(model.folder, append:true) } }
            }.padding(16).disabled(model.busy)
        }
        .serviceFailure(child ? "" : model.errorText)
        .recordEmpty(model.loaded && model.orders.isEmpty && !model.busy && model.errorText.isEmpty,
                     "wrench.and.screwdriver", model.folder == .draft ? "暂无草稿" : "暂无工单")
        .safeAreaInset(edge: .top, spacing: 0) {
            ServiceTopBar {
                RecordActions(refreshLabel: "刷新工单", refresh: { model.refresh(model.folder) },
                              createLabel: "新建报修", create: { creating = true }, busy: model.busy)
            }.padding(.horizontal, 16)
        }
        .onAppear { if !model.loaded { model.refresh(model.folder) } }
        .confirmationDialog("选择报修类型", isPresented:$creating, titleVisibility:.visible) {
            ForEach(RepairCatalog.all) { item in Button(item.title + " · " + item.subtitle) { model.edit(item) } }
        }
        .sheet(isPresented: Binding(get: { child }, set: { if !$0 && child { model.close() } })) {
            CampusDetailSheet(title: model.form?.catalog.title ?? "工单详情", onClose: {
                if model.dirty && !model.uncertain { leaving = true }
                else { model.close() }
            }, closeDisabled: model.busy, requiresCloseConfirmation: model.dirty) {
                List {
                    if let form = model.form { RepairEditor(model:model, form:form) }
                    else if let detail = model.detail { RepairDetails(model:model, detail:detail) }
                }
                .buttonStyle(.borderless)
                .serviceFailure(model.errorText)
                .disabled(model.busy || model.uncertain)
                .safeAreaInset(edge:.bottom) { feedback.padding(.horizontal).background(.thinMaterial) }
                .confirmationDialog("保留未保存的修改？", isPresented:$leaving, titleVisibility:.visible) {
                    if model.form?.canSave == true { Button("保存草稿") { model.submit(saving:true) } }
                    Button("放弃修改", role:.destructive) { model.close() }
                    Button("继续编辑", role:.cancel) {}
                }
                .sheet(item:$model.choosing) { field in
                    if let form = model.form { RepairChoices(model:model, form:form, field:field) }
                }
            }
        }
    }
    private var feedback: some View {
        VStack {
            if model.busy { ProgressView() }

            if !model.notice.isEmpty { Text(model.notice).foregroundStyle(HUNAUColors.primary) }
        }
    }
}

private struct RepairEditor: View {
    @ObservedObject var model: RepairModel
    let form: RepairForm
    @State private var confirming = false
    var body: some View {
        ForEach(form.fields.filter { !$0.hidden }) { field in
            let title = field.label + (field.required ? " *" : "")
            Section(title) {
                input(field)
                if model.showValidation && form.invalid(field) {
                    Text(field.mobile ? "请输入正确的 11 位手机号" : "请填写有效的" + field.label).foregroundStyle(.red)
                }
            }.disabled(field.readonly)
        }
        HStack {
            if form.canSave { Button("保存草稿") { model.submit(saving:true) }.frame(maxWidth:.infinity) }
            CampusActionButton(label:"提交报修", action:{ confirming = true }, enabled:!form.submit.isEmpty)
        }
        .alert("确认提交报修？", isPresented:$confirming) {
            Button("取消",role:.cancel) {}
            Button("确认") { model.submit(saving:false) }
        }
        if form.submit.isEmpty { Text("平台未提供提交操作，请返回重试").foregroundStyle(.red) }
    }

    @ViewBuilder private func input(_ field: RepairField) -> some View {
        let text = form.values.display(field.id)
        if field.upload {
            ForEach(Array((form.files[field.id] ?? []).enumerated()),id:\.offset) { _, file in
                RepairAttachment(api:model.api, file:file, remove: { model.delete(field,id:file.field("id","file_id")) })
            }
            if !field.readonly { RepairImagePicker(model:model, field:field) }
        } else if field.id == "yyrq" && form.weekly {
            week(field)
        } else if field.id == "yywxsj", let schedule = model.schedule {
            if !schedule.message.isEmpty { Text(schedule.message).foregroundStyle(.red) }
            ForEach(schedule.slots) { slot in
                let full = schedule.full.contains(slot.id)
                let selected = form.values.ref(field.id) == slot.id
                Button { model.change(field,slot.object) } label: {
                    LabeledContent(slot.label,value: full ? "已满" : (selected ? "已选" : "可预约")).frame(minHeight:44)
                }.disabled(!schedule.accepts(slot.id))
            }
        } else if field.date {
            let time = field.id != "yyrq" && field.editor == "datetimepicker"
            ServiceDateButton(title:"选择日期", raw:SchoolDate.display(text,day:!time), time:time) { date in
                model.pick(field,day:time ? date : SchoolDate.calendar.startOfDay(for:date))
            }
        } else if field.choice {
            let waiting = !field.parent.isEmpty && form.values.display(field.parent).isEmpty
            if field.slot && (waiting || (field.id == "yywxsj" && form.weekly)) { Text(text.or("请先选择预约日期")) }
            else if field.building && waiting { Text(field.parkBuilding ? "请先选择所在园区" : "请先选择报修区域") }
            else if field.facility && (waiting || form.values.display(field.projectKey).isEmpty) { Text("请先选择报修项目和区域") }
            else { Button(text.or("请选择")) { model.choosing = field }.frame(minHeight:44) }
        } else {
            CampusTextField(text: Binding(get: { model.form?.values[field.id] as? String ?? text },
                                          set: { model.change(field,$0) }),
                            label:field.label,axis:field.editor == "textarea" ? .vertical : .horizontal)
                .keyboardType(field.mobile ? .phonePad : .default)
        }
    }

    private func week(_ field: RepairField) -> some View {
        VStack(alignment:.leading) {
            Button("刷新预约日期") { model.loadWeek(refresh:true) }
            ScrollView(.horizontal,showsIndicators:false) {
                HStack {
                    ForEach(model.week,id:\.self) { day in
                        let result = model.days[day]
                        let waiting = result == nil && !model.failed.contains(day)
                        let selected = SchoolDate.parse(form.values.display(field.id)) == day
                        Button { model.pick(field,day:day) } label: {
                            VStack {
                                Text(String(SchoolDate.text(day,day:true).suffix(5)))
                                Text(status(day,result,waiting,selected)).font(.caption)
                            }.padding(10).campusGlass(radius:14)
                        }.disabled(day.repairWeekend || waiting || result?.soldOut == true)
                    }
                }.padding(.vertical,4)
            }
        }
    }
    private func status(_ day: Date, _ result: RepairSchedule?, _ waiting: Bool, _ selected: Bool) -> String {
        if day.repairWeekend { return "周末" }
        if waiting { return "查询中" }
        if result?.soldOut == true { return "已满" }
        if result?.message.isEmpty != true { return "重试" }
        return selected ? "已选" : "可预约"
    }
}

private struct RepairChoices: View {
    @ObservedObject var model: RepairModel
    let form: RepairForm
    let field: RepairField
    @State private var query = ""
    @State private var rows = [RepairChoice]()
    @State private var errorText = ""
    @State private var loading = false
    @State private var attempt = 0
    var body: some View {
        CampusDetailSheet(title: field.label) {
            List {
                if !field.required { Button("清除选择") { model.change(field,""); model.choosing = nil } }
                if loading { ProgressView() }
                else if !errorText.isEmpty { Text(errorText); Button("刷新选项") { attempt += 1 } }
                else if rows.isEmpty { Text("暂无可选项") }
                ForEach(rows) { row in
                    Button(row.label) { model.change(field,row.object); model.choosing = nil }
                }
            }.searchable(text:$query)
            .task(id:"\(query)-\(attempt)") {
                let term = query.serviceTrim
                loading = true
                errorText = ""
                rows = []
                do {
                    if !term.isEmpty { try await Task.sleep(for:.milliseconds(250)) }
                    let f = field, snapshot = form
                    let choices = try await model.api.read { try await $0.choices(f,form:snapshot,query:term) }
                    try Task.checkCancellation()
                    rows = choices
                } catch { if !Task.isCancelled { errorText = error.localizedDescription } }
                if !Task.isCancelled { loading = false }
            }
        }
    }
}
