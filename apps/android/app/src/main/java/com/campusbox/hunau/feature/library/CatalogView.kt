package com.campusbox.hunau.feature.library

import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import com.campusbox.hunau.R
import com.campusbox.hunau.app.*
import com.campusbox.hunau.navigation.ChildBack
import com.campusbox.hunau.ui.*
import java.time.*

@Composable internal fun BookDetails(title:String,detail:BookDetail){
    val type=MaterialTheme.typography
    @Composable fun fields(rows:List<Pair<String,String>>){
        rows.forEach { (label,value) ->
            val key=listOf("馆藏","位置","索书","状态","借阅").any { it in label }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                if(label.isNotEmpty())Text(label,Modifier.width(78.dp),style=type.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value,Modifier.weight(1f),style=if(key)type.titleSmall else type.bodyMedium,
                    color=if(key)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    androidx.compose.foundation.text.selection.SelectionContainer {
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,style=type.titleMedium)
            if(detail.fields.isNotEmpty()){
                Text("书目资料",style=type.titleSmall)
                fields(detail.fields)
            }
            if(detail.copies.isNotEmpty())Text("馆藏信息",style=type.titleMedium)
            detail.copies.forEach { copy ->
                HorizontalDivider()
                fields(copy)
            }
        }
    }
}


internal fun LazyListScope.catalog(m: LibraryModel) = with(m) {
        item {
        CampusTextField(keyword,{resetSearch();keyword=it},"检索馆藏")
        FilterOptions("检索字段",kinds,kind) { resetSearch();kind=it }
        CampusActionButton("查询", {search()},Modifier.fillMaxWidth(),!busy && keyword.isNotBlank())
    }
    if(count>0) item { Text("共 $count 条结果") }
    items(books) { v ->
        Row(Modifier.fillMaxWidth().campusGlass().clickable(enabled=!busy){detail(v)}.padding(16.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(v.title,style=MaterialTheme.typography.titleMedium,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                v.info.lines().filter(String::isNotBlank).forEach { line ->
                    val call=line.startsWith("索书号")
                    Text(line,style=when {call->MaterialTheme.typography.titleSmall
                        line.startsWith("ISBN")->MaterialTheme.typography.bodySmall
                        else->MaterialTheme.typography.bodyMedium},
                        color=if(call)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("›",style=MaterialTheme.typography.headlineSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if(books.size<count) item { CampusGlassButton("加载更多",{search(page+1)},enabled=!busy) }
}
