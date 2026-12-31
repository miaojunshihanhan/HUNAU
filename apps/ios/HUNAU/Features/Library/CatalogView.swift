import SwiftUI
import Combine
import QuartzCore

extension LibraryPageView {
    func bookFields(_ rows:[BookDetail.Field]) -> some View {
        ForEach(rows.indices,id:\.self) { i in
            let (label,value) = rows[i]
            let key = ["馆藏","位置","索书","状态","借阅"].contains { label.contains($0) }
            HStack(alignment:.top,spacing:10) {
                if !label.isEmpty {
                    Text(label).foregroundStyle(.secondary).frame(width:78,alignment:.leading)
                }
                Text(value).fontWeight(key ? .semibold : .regular)
                    .foregroundStyle(key ? HUNAUColors.primary : Color.primary)
                    .frame(maxWidth:.infinity,alignment:.leading)
            }.font(.subheadline)
        }
    }
    func bookDetails(_ title:String,_ detail:BookDetail) -> some View {
        VStack(alignment:.leading,spacing:10) {
            Text(title).font(.headline)
            if !detail.fields.isEmpty {
                Text("书目资料").font(.subheadline.bold())
                bookFields(detail.fields)
            }
            if !detail.copies.isEmpty { Text("馆藏信息").font(.headline) }
            ForEach(detail.copies.indices,id:\.self) { index in
                Divider()
                bookFields(detail.copies[index])
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
    @ViewBuilder var catalog:some View {
        CampusTextField(text:$m.keyword,label:"检索馆藏").onChange(of:m.keyword) { _ in m.reset() }
        FilterOptions(title:"检索字段",keys:["title","author","isbn"],labels:["title":"书名","author":"作者","isbn":"ISBN"],
                      selection:$m.kind).onChange(of:m.kind) { _ in m.reset() }
        CampusActionButton(label:"查询",action:{ m.search() },enabled:!m.busy && !m.keyword.isEmpty)
        if m.count > 0 { Text("共 \(m.count) 条结果") }
        ForEach(m.books.indices,id:\.self) { i in
            let v = m.books[i]
            Button { m.detail(v) } label: {
                HStack(spacing:10) {
                    VStack(alignment:.leading,spacing:6) {
                        Text(v.title).font(.headline).fixedSize(horizontal:false,vertical:true)
                        let lines = v.info.split(separator:"\n").map(String.init)
                        ForEach(lines.indices,id:\.self) { j in
                            let line = lines[j]
                            if line.hasPrefix("索书号") {
                                Text(line).font(.subheadline.bold()).foregroundStyle(HUNAUColors.primary)
                            } else {
                                Text(line).font(line.hasPrefix("ISBN") ? .caption : .subheadline).foregroundStyle(.secondary)
                            }
                        }
                    }.frame(maxWidth:.infinity,alignment:.leading)
                    Image(systemName:"chevron.right").foregroundStyle(.secondary)
                }.padding().campusGlass()
            }.buttonStyle(.plain).disabled(m.busy)
        }
        if m.books.count < m.count { CampusGlassButton(label:"加载更多",action:{m.search(m.page+1)},enabled:!m.busy) }
        if m.ready && m.page > 0 && m.books.isEmpty { empty("暂无馆藏") }
    }
}
