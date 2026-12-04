package ru.rockxi.fff.ui.harness
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ru.rockxi.fff.data.harness.*
import ru.rockxi.fff.data.finance.*
import java.time.LocalDate
import java.util.UUID

internal sealed interface HarnessPhase{data object Unpaired:HarnessPhase;data object Paired:HarnessPhase;data object Revoking:HarnessPhase}
internal data class HarnessFinanceExport(val id:Long,val format:FinanceReportExporter.Format,val content:String,val fileName:String,val mimeType:String)
internal data class HarnessState(val phase:HarnessPhase=HarnessPhase.Unpaired,val conversations:List<HarnessConversation> = emptyList(),val selected:HarnessConversation?=null,val messages:List<ServerMessage> = emptyList(),val draft:String="",val nextBefore:Long?=null,val loading:Boolean=false,val loadingOlder:Boolean=false,val sending:Boolean=false,val steps:List<String> = emptyList(),val stepsAnswerId:String?=null,val error:String?=null,val retryText:String?=null,val composerError:String?=null,val showArchived:Boolean=false,val prependedCount:Int=0,val codexAuth:CodexAuth=CodexAuth(CodexAuthState.UNKNOWN),val codexModels:List<String> = emptyList(),val provider:HarnessProvider=HarnessProvider.AGENT,val selectedModel:String?=null,val codexBusy:Boolean=false,val sources:Set<String> = emptySet(),val financeEnabled:Boolean=false,val financeRange:FinanceAnalyticsRange=FinanceAnalyticsRange.currentMonth(),val financeRangeLabel:String="Текущий месяц",val financeBusy:Boolean=false,val financeExport:HarnessFinanceExport?=null)
internal class HarnessViewModel(private val api:HarnessApi,private val tokens:HarnessTokenStore,private val io:CoroutineDispatcher=Dispatchers.IO,private val finance:HarnessFinanceSource?=null,private val miniapps:MiniappSource={_,_->"{}"}):ViewModel(){
 private var screenActive=false;private var token=tokens.load();private var pending=tokens.pendingRevoke();private var pendingAssistantAfter:Pair<String,Long>?=null;private val mutable=MutableStateFlow(HarnessState(phase=if(pending!=null)HarnessPhase.Revoking else if(token!=null)HarnessPhase.Paired else HarnessPhase.Unpaired));val state=mutable.asStateFlow();private var connectJob:Job?=null;private var codexPoll:Job?=null;private var codexStatusJob:Job?=null;private var codexCommandJob:Job?=null;private var codexGeneration=0L
 init{if(pending!=null)retryPendingRevoke() else if(token!=null)refreshConversations()}
 fun setScreenActive(active:Boolean){if(screenActive==active)return;screenActive=active;if(!active){codexPoll?.cancel();codexStatusJob?.cancel()}else if(token!=null){if(mutable.value.codexAuth.state==CodexAuthState.PENDING)startCodexPoll() else refreshCodexAuth()}}
 fun connect(accessKey:String){val key=accessKey.trim();if(key.isEmpty()||mutable.value.loading||connectJob?.isActive==true)return;mutable.value=mutable.value.copy(loading=true,error=null);connectJob=viewModelScope.launch{try{val bearer=withContext(io){api.exchangeAccessKey(tokens.deviceId(),key)};token=bearer;tokens.save(bearer);mutable.value=mutable.value.copy(phase=HarnessPhase.Paired,loading=false);refreshConversations();if(screenActive)refreshCodexAuth()}catch(c:CancellationException){throw c}catch(_:HarnessUnauthorized){mutable.value=mutable.value.copy(phase=HarnessPhase.Unpaired,loading=false,error="Неверный ключ доступа") }catch(e:Throwable){mutable.value=mutable.value.copy(phase=HarnessPhase.Unpaired,loading=false,error=e.message?:("Ошибка сети"))}}}
 fun refreshConversations(){val bearer=token?:return;mutable.value=mutable.value.copy(loading=true,error=null);viewModelScope.launch{call{api.listConversations(bearer,mutable.value.showArchived)}?.let{all->val standalone=all.filter{it.kind==ConversationKind.HARNESS};val list=if(mutable.value.showArchived)standalone.filter{it.archived}else standalone.filter{!it.archived};mutable.value=mutable.value.copy(conversations=list.sortedByDescending{it.updatedAt},loading=false)}}}
 fun toggleArchived(){mutable.value=mutable.value.copy(showArchived=!mutable.value.showArchived);refreshConversations()}
 fun create(title:String){mutate{api.createConversation(it,title.trim()).also(::open)}}
 fun rename(title:String){val c=mutable.value.selected?:return;mutate{api.updateConversation(it,c.id,title=title.trim()).also(::replace)}}
 fun archive(value:Boolean){val c=mutable.value.selected?:return;mutate{api.updateConversation(it,c.id,archived=value);close();refreshConversations()}}
 fun delete(){val c=mutable.value.selected?:return;mutate{api.deleteConversation(it,c.id);close();refreshConversations()}}
 fun open(c:HarnessConversation){if(c.kind!=ConversationKind.HARNESS)return;pendingAssistantAfter=null;val provider=tokens.provider(c.id);mutable.value=mutable.value.copy(sending=false,steps=emptyList(),stepsAnswerId=null,sources=tokens.sources(c.id),financeEnabled="finance" in tokens.sources(c.id),selected=c,messages=emptyList(),draft=tokens.draft(c.id),nextBefore=null,loading=true,error=null,retryText=null,composerError=null,prependedCount=0,provider=provider,selectedModel=tokens.model(c.id));loadMessages();normalizeCodexSelection()}
 fun close(){pendingAssistantAfter=null;mutable.value=mutable.value.copy(selected=null,messages=emptyList(),draft="",error=null)}
 fun updateDraft(value:String){val c=mutable.value.selected?:return;val clean=truncateUtf8(value,MAX_MESSAGE_BYTES);tokens.saveDraft(c.id,clean);mutable.value=mutable.value.copy(draft=clean,composerError=if(clean!=value)"Лимит — 20 000 байт UTF-8" else null)}
 fun selectProvider(provider:HarnessProvider){val c=mutable.value.selected?:return;if(provider==HarnessProvider.CODEX&&(mutable.value.codexAuth.state!=CodexAuthState.CONNECTED||mutable.value.codexModels.isEmpty()))return;tokens.saveProvider(c.id,provider);mutable.value=mutable.value.copy(provider=provider);normalizeCodexSelection()}
 fun selectModel(model:String){val c=mutable.value.selected?:return;if(model !in mutable.value.codexModels)return;tokens.saveModel(c.id,model);mutable.value=mutable.value.copy(selectedModel=model,provider=HarnessProvider.CODEX);tokens.saveProvider(c.id,HarnessProvider.CODEX)}
 fun setFinanceEnabled(enabled:Boolean) = setSource("finance",enabled)
 fun setSource(key:String, enabled:Boolean) {
    val state=mutable.value
    val id=state.selected?.id ?: return
    if(state.sending) return
    val sources=if(enabled) state.sources+key else state.sources-key
    tokens.saveSources(id,sources)
    tokens.savePendingMessage(id,null)
    mutable.value=state.copy(sources=sources,financeEnabled="finance" in sources,error=null)
 }
 fun selectFinancePreset(preset:FinanceAnalyticsPreset){if(preset==FinanceAnalyticsPreset.CUSTOM)return;mutable.value=mutable.value.copy(financeRange=FinanceAnalyticsRange.preset(preset),financeRangeLabel=financePresetLabel(preset),error=null)}
 fun selectFinanceCustomRange(start:LocalDate,end:LocalDate){runCatching{FinanceAnalyticsRange.custom(start,end)}.onSuccess{mutable.value=mutable.value.copy(financeRange=it,financeRangeLabel="${formatDate(start)} — ${formatDate(end)}",error=null)}.onFailure{mutable.value=mutable.value.copy(error=it.message)}}
 fun exportFinance(format:FinanceReportExporter.Format){exportFinance(format,mutable.value.financeRange)}
 private fun exportFinance(format:FinanceReportExporter.Format,range:FinanceAnalyticsRange){val source=finance?:return;if(mutable.value.financeBusy)return;mutable.value=mutable.value.copy(financeBusy=true,error=null);viewModelScope.launch{try{val content=withContext(io){source.export(range,format)};val extension=if(format==FinanceReportExporter.Format.CSV)"csv" else "json";mutable.value=mutable.value.copy(financeBusy=false,financeExport=HarnessFinanceExport(System.nanoTime(),format,content,"fff-finance-${range.startInclusive?:"all"}-${range.endInclusive?:"all"}.$extension",if(format==FinanceReportExporter.Format.CSV)"text/csv" else "application/json"))}catch(c:CancellationException){throw c}catch(e:Throwable){mutable.value=mutable.value.copy(financeBusy=false,error=e.message?:"Не удалось создать отчёт")}}}
 fun consumeFinanceExport(id:Long){if(mutable.value.financeExport?.id==id)mutable.value=mutable.value.copy(financeExport=null)}
 fun loadOlder(){if(mutable.value.nextBefore==null||mutable.value.loadingOlder)return;loadMessages(true)}
 private fun loadMessages(older:Boolean=false){val bearer=token?:return;val c=mutable.value.selected?:return;if(older)mutable.value=mutable.value.copy(loadingOlder=true);viewModelScope.launch{val page=call{api.messages(bearer,c.id,if(older)mutable.value.nextBefore else null)};applyPage(c.id,page,older)}}
 private fun applyPage(id:String,page:MessagePage?,older:Boolean,mergeLatest:Boolean=false){if(page==null||mutable.value.selected?.id!=id)return;val prior=mutable.value.messages;val merged=if(older||mergeLatest)(page.items+prior)else page.items;val awaited=pendingAssistantAfter;val answered=awaited?.first==id&&page.items.any{it.role=="assistant"&&it.sequence>awaited.second};if(answered)pendingAssistantAfter=null;mutable.value=mutable.value.copy(messages=merged.distinctBy{it.id}.sortedBy{it.sequence},nextBefore=if(mergeLatest)mutable.value.nextBefore else page.nextBefore,loading=false,loadingOlder=false,sending=if(answered)false else mutable.value.sending,prependedCount=if(older)(merged.map{it.id}.toSet()-prior.map{it.id}.toSet()).size else 0)}
 fun send(){val c=mutable.value.selected?:return;val text=mutable.value.draft.trim();if(text.isEmpty()||mutable.value.sending)return;if(text.toByteArray().size>MAX_MESSAGE_BYTES){mutable.value=mutable.value.copy(composerError="Лимит — 20 000 байт UTF-8");return};sendText(c,text)}
 fun retry(){val c=mutable.value.selected?:return;val text=mutable.value.retryText?:return;val pending=tokens.pendingMessage(c.id);if(pending?.text==text)dispatchSend(c,pending)else sendText(c,text)}
 private fun sendText(c:HarnessConversation,text:String){val provider=mutable.value.provider;val model=if(provider==HarnessProvider.CODEX)mutable.value.selectedModel else null;if(provider==HarnessProvider.CODEX&&model==null){mutable.value=mutable.value.copy(composerError="Выберите модель Codex");return};val prior=tokens.pendingMessage(c.id)?.takeIf { it.financeContext==null || mutable.value.financeEnabled };if(prior?.text==text&&prior.provider==provider&&prior.model==model){dispatchSend(c,prior);return};val clientId=UUID.randomUUID().toString();val snapshot=mutable.value
 val bearer=token ?: return
 mutable.value=snapshot.copy(sending=true,error=null,retryText=null)
 viewModelScope.launch {
    val request=call {
        val range=snapshot.financeRange.takeIf { snapshot.financeEnabled }
        val context=range?.let { requireNotNull(finance).context(it) }
        PendingHarnessMessage(clientId,text,provider,model,context,range,miniapps(snapshot.sources,bearer))
    }
    if(request==null){mutable.value=mutable.value.copy(sending=false,retryText=text);return@launch}
    tokens.savePendingMessage(c.id,request);dispatchSend(c,request)}}
 private fun dispatchSend(c: HarnessConversation, request: PendingHarnessMessage) {
    val bearer = token ?: return
    mutable.value = mutable.value.copy(sending=true, steps=emptyList(), stepsAnswerId=null, error=null, retryText=null)
    viewModelScope.launch {
        val observer = launch {
            while (isActive && mutable.value.selected?.id == c.id) {
                delay(1200)
                if (!screenActive) continue
                try {
                    val steps = withContext(io) { api.progress(bearer,c.id,request.clientId) }
                    if (steps.isNotEmpty() && mutable.value.selected?.id == c.id) mutable.value=mutable.value.copy(steps=steps)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // A missed progress poll must not interrupt delivery of the answer.
                    delay(2000)
                }
            }
        }
        val result = try {
            call { api.send(bearer,c.id,request.text,request.clientId,request.provider,request.model,request.financeContext,request.miniappData) }
        } finally {
            observer.cancel()
        }
        if (result != null) {
            tokens.savePendingMessage(c.id,null)
            tokens.saveDraft(c.id,"")
        }
        if (mutable.value.selected?.id != c.id) return@launch
        if (result == null) {
            mutable.value=mutable.value.copy(sending=false,retryText=request.text)
            return@launch
        }
        pendingAssistantAfter=if(result.pending)c.id to result.message.sequence else null
        mutable.value=mutable.value.copy(draft="",sending=result.pending,retryText=null,composerError=null,
            steps=result.steps.ifEmpty { mutable.value.steps }, stepsAnswerId=result.answer?.id)
        result.exportFormat?.let { format -> request.financeRange?.let { range -> exportFinance(format,range) } }
        loadMessages()
        refreshConversations()
    }
 }
 fun refreshCodexAuth(){val bearer=token?:return;if(mutable.value.codexBusy)return;val generation=nextCodexGeneration(cancelPoll=true);codexStatusJob=viewModelScope.launch{val auth=readCodexStatus(bearer)?:return@launch;if(generation==codexGeneration&&!mutable.value.codexBusy)applyCodexAuth(auth,generation)}}
 fun startCodexAuth(){runCodexCommand{api.startCodexAuth(it)}}
 fun restartCodexAuth(){val bearer=token?:return;if(mutable.value.codexBusy||codexCommandJob?.isActive==true)return;val generation=nextCodexGeneration(cancelPoll=true);mutable.value=mutable.value.copy(codexBusy=true,error=null);codexCommandJob=viewModelScope.launch{val loggedOut=call{api.logoutCodex(bearer)};if(generation!=codexGeneration)return@launch;if(loggedOut==null){mutable.value=mutable.value.copy(codexBusy=false);return@launch};applyCodexAuth(CodexAuth(CodexAuthState.DISCONNECTED),generation);val auth=call{api.startCodexAuth(bearer)};if(generation!=codexGeneration)return@launch;mutable.value=mutable.value.copy(codexBusy=false);if(auth!=null)applyCodexAuth(auth,generation)}}
 fun logoutCodex(){runCodexCommand{api.logoutCodex(it)}}
 private fun runCodexCommand(block:suspend(String)->CodexAuth){val bearer=token?:return;if(mutable.value.codexBusy||codexCommandJob?.isActive==true)return;val generation=nextCodexGeneration(cancelPoll=true);mutable.value=mutable.value.copy(codexBusy=true,error=null);codexCommandJob=viewModelScope.launch{val auth=call{block(bearer)};if(generation!=codexGeneration)return@launch;mutable.value=mutable.value.copy(codexBusy=false);if(auth!=null)applyCodexAuth(auth,generation)}}
 private fun nextCodexGeneration(cancelPoll:Boolean):Long{codexGeneration++;codexStatusJob?.cancel();if(cancelPoll)codexPoll?.cancel();return codexGeneration}
 private fun applyCodexAuth(auth:CodexAuth,generation:Long=codexGeneration){if(generation!=codexGeneration)return;mutable.value=mutable.value.copy(codexAuth=auth);when(auth.state){CodexAuthState.CONNECTED->loadCodexModels(generation);CodexAuthState.PENDING->if(screenActive)startCodexPoll(generation);CodexAuthState.DISCONNECTED->{codexPoll?.cancel();tokens.resetCodexProviders();mutable.value=mutable.value.copy(codexAuth=CodexAuth(CodexAuthState.DISCONNECTED),codexModels=emptyList(),provider=HarnessProvider.AGENT,selectedModel=null)};CodexAuthState.UNKNOWN->Unit}}
 private fun loadCodexModels(generation:Long){val bearer=token?:return;viewModelScope.launch{val models=call{api.codexModels(bearer)}?:return@launch;if(generation!=codexGeneration)return@launch;mutable.value=mutable.value.copy(codexModels=models);normalizeCodexSelection()}}
 private fun normalizeCodexSelection(){val c=mutable.value.selected?:return;val models=mutable.value.codexModels;val selected=mutable.value.selectedModel?.takeIf{it in models}?:tokens.model(c.id)?.takeIf{it in models}?:models.firstOrNull();if(selected!=mutable.value.selectedModel)mutable.value=mutable.value.copy(selectedModel=selected);if(models.isNotEmpty())tokens.saveModel(c.id,selected);val unavailable=mutable.value.codexAuth.state==CodexAuthState.DISCONNECTED||mutable.value.codexAuth.state==CodexAuthState.CONNECTED&&selected==null;if(mutable.value.provider==HarnessProvider.CODEX&&unavailable){tokens.saveProvider(c.id,HarnessProvider.AGENT);mutable.value=mutable.value.copy(provider=HarnessProvider.AGENT)}}
 private suspend fun readCodexStatus(bearer: String): CodexAuth? {
  return call {
   withTimeoutOrNull(15 * 60_000L) {
    var networkDelay = CODEX_POLL_MS
    while (currentCoroutineContext().isActive) {
     val retryDelay = try {
      return@withTimeoutOrNull api.codexAuthStatus(bearer)
     } catch (e: HarnessStatusRetry) {
      e.waitMillis
     } catch (e: java.io.IOException) {
      networkDelay
     }
     delay(retryDelay)
     networkDelay = (networkDelay * 2).coerceAtMost(30_000L)
    }
    null
   } ?: error("Не удалось проверить вход в Codex. Проверьте сеть и снова откройте Harness.")
  }
 }
 private fun startCodexPoll(generation:Long=codexGeneration){
  if(codexPoll?.isActive==true)return
  val bearer=token?:return
  if(!screenActive||mutable.value.codexAuth.state!=CodexAuthState.PENDING)return
  codexPoll=viewModelScope.launch{
   repeat(CODEX_POLL_LIMIT){
    delay(CODEX_POLL_MS)
    if(!screenActive||generation!=codexGeneration||mutable.value.codexAuth.state!=CodexAuthState.PENDING)return@launch
    val auth=readCodexStatus(bearer)?:return@launch
    if(generation!=codexGeneration)return@launch
    applyCodexAuth(auth,generation)
    if(auth.state!=CodexAuthState.PENDING)return@launch
   }
   if(mutable.value.codexAuth.state==CodexAuthState.PENDING)mutable.value=mutable.value.copy(error="Время ожидания входа Codex истекло. Можно запросить новый код.")
  }
 }
 private fun replace(c:HarnessConversation){mutable.value=mutable.value.copy(selected=c,conversations=mutable.value.conversations.map{if(it.id==c.id)c else it})}
 private fun mutate(block:suspend(String)->Unit){val bearer=token?:return;mutable.value=mutable.value.copy(loading=true,error=null);viewModelScope.launch{call{block(bearer)};mutable.value=mutable.value.copy(loading=false)}}
 private suspend fun<T> call(block:suspend()->T):T?=try{withContext(io){block()}}catch(c:CancellationException){throw c}catch(_:HarnessUnauthorized){tokens.clear();token=null;mutable.value=HarnessState(error="Сессия истекла. Подключите устройство снова.");null}catch(e:Throwable){mutable.value=mutable.value.copy(loading=false,loadingOlder=false,sending=false,error=e.message?:"Ошибка сети");null}
 fun unpair(){connectJob?.cancel();nextCodexGeneration(cancelPoll=true);codexCommandJob?.cancel();val bearer=token?:return;tokens.moveToPendingRevoke(bearer);pending=bearer;token=null;retryPendingRevoke()}
 fun retryPendingRevoke(){val bearer=pending?:tokens.pendingRevoke()?.also{pending=it}?:run{mutable.value=HarnessState();return};mutable.value=HarnessState(phase=HarnessPhase.Revoking,loading=true);viewModelScope.launch{try{withContext(io){api.revoke(bearer)};tokens.clearPendingRevoke();pending=null;mutable.value=HarnessState()}catch(_:HarnessUnauthorized){tokens.clearPendingRevoke();pending=null;mutable.value=HarnessState()}catch(e:Throwable){mutable.value=HarnessState(phase=HarnessPhase.Revoking,error=e.message)}}}
 companion object{const val MAX_MESSAGE_BYTES=20_000;const val CODEX_POLL_MS=3000L;const val CODEX_POLL_LIMIT=300;fun truncateUtf8(value:String,max:Int):String{var used=0;var end=0;while(end<value.length){val cp=value.codePointAt(end);val chars=Character.charCount(cp);val bytes=String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size;if(used+bytes>max)break;used+=bytes;end+=chars};return value.substring(0,end)};fun financePresetLabel(preset:FinanceAnalyticsPreset)=when(preset){FinanceAnalyticsPreset.MONTH->"Месяц";FinanceAnalyticsPreset.QUARTER->"Квартал";FinanceAnalyticsPreset.HALF_YEAR->"Полгода";FinanceAnalyticsPreset.YEAR->"Год";FinanceAnalyticsPreset.ALL_TIME->"Всё время";FinanceAnalyticsPreset.CUSTOM->"Свой период"};private fun formatDate(value:LocalDate)="%02d.%02d.%04d".format(value.dayOfMonth,value.monthValue,value.year);fun factory(api:HarnessApi,tokens:HarnessTokenStore,finance:HarnessFinanceSource?=null,miniapps:MiniappSource={_,_->"{}"})=object:ViewModelProvider.Factory{@Suppress("UNCHECKED_CAST")override fun<T:ViewModel>create(modelClass:Class<T>):T=HarnessViewModel(api,tokens,finance=finance,miniapps=miniapps) as T}}
}
