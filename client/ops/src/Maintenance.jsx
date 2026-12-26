import React, {useEffect,useRef,useState} from 'react';
import {request} from './api';
import {Action, CopyButton, Field, Load, Message, Panel, Primary, Table, useLoad, useTask} from './ui';
import {confirmAction, notify} from './feedback';

const restore='docker compose run --rm --no-deps --entrypoint java api -Dloader.main=com.j.joker.operations.MaintenanceRestore -cp /srv/joker/joker-api.jar org.springframework.boot.loader.launch.PropertiesLauncher';
const apiPath='workbench/maintenance';

function formatGiB(bytes) {
  if (typeof bytes !== 'number' || bytes < 0) return '未知';
  return (bytes / 1073741824).toFixed(2) + ' GiB';
}

export default function Maintenance(){
  const state=useLoad(apiPath);
  const task=useTask();
  const [liveData,setLiveData]=useState(null);
  const [pollWarning,setPollWarning]=useState('');
  const [selected,select]=useState(''),[database,confirmDatabase]=useState('');
  useEffect(()=>{
    if(state.data){setLiveData(state.data);setPollWarning('');}
  },[state.data]);
  const current=liveData||state.data;
  const creating=Boolean(current?.creating);

  // 备份执行中采用独立后台轮询，遇网络抖动保留当前页面并自动退避重试，避免页面清空导致轮询中断
  useEffect(()=>{
    if(!creating)return;
    let cancelled=false, timer=null;
    const controller=new AbortController();
    async function poll(){
      try{
        const next=await request(apiPath,undefined,controller.signal);
        if(cancelled)return;
        setLiveData(next);
        setPollWarning('');
        if(next?.creating){
          timer=setTimeout(poll,2500);
        }
      }catch(e){
        if(cancelled||e.name==='AbortError')return;
        setPollWarning('轮询备份进度时网络暂不可用，正在自动重试…');
        timer=setTimeout(poll,4000);
      }
    }
    timer=setTimeout(poll,2500);
    return ()=>{cancelled=true;controller.abort();if(timer)clearTimeout(timer);};
  },[creating]);

  const refreshAbortRef=useRef(null);
  const mountedRef=useRef(true);
  useEffect(()=>{
    mountedRef.current=true;
    return ()=>{mountedRef.current=false;refreshAbortRef.current?.abort();};
  },[]);

  async function refreshNow(){
    refreshAbortRef.current?.abort();
    const controller=new AbortController();
    refreshAbortRef.current=controller;
    try{
      const next=await request(apiPath,undefined,controller.signal);
      if(!mountedRef.current||controller.signal.aborted)return;
      setLiveData(next);
      setPollWarning('');
    }catch(e){
      if(!mountedRef.current||controller.signal.aborted||e?.name==='AbortError')return;
      state.reload();
    }
  }
  async function backup(){
    const ok = await confirmAction({
      title: '创建业务库备份',
      message: '备份将导出当前 MySQL 业务库表结构与数据，大库导出期间请避免在高峰期执行。确认立即备份？',
      confirmLabel: '开始备份',
    });
    if (!ok) return;
    task.run(async()=>{await request(apiPath+'/backup',{});await refreshNow();notify('已提交备份任务。');});
  }
  async function verifyBackup(id){
    task.run(async()=>{
      const res=await request(apiPath+'/verify',{id});
      const msg=res.schemaMatches
        ? `备份 ${id.slice(0,12)} 完整性与当前库结构校验通过（${(res.bytes/1048576).toFixed(2)} MiB）。`
        : `备份 ${id.slice(0,12)} 压缩文件 SHA-256 完整，但当前库结构指纹与备份不一致，请勿直接覆盖还原。`;
      notify(msg,{tone:res.schemaMatches?'good':'warn'});
      return msg;
    });
  }
  function queue(event){
    event.preventDefault();
    task.run(async()=>{
      await request(apiPath+'/restore',{id:selected,database});
      select('');confirmDatabase('');await refreshNow();notify('还原单已登记，请在停写窗口执行。');
    });
  }
  async function cancel(id){
    const ok = await confirmAction({
      title: '取消待执行还原单',
      message: '确认取消待执行的数据库还原单？',
      confirmLabel: '确认取消',
      danger: true,
    });
    if (!ok) return;
    task.run(async()=>{await request(apiPath+'/cancel',{id});await refreshNow();notify('还原单已取消。');});
  }
  async function removeBackup(id){
    const ok = await confirmAction({
      title: '删除历史备份快照',
      message: '确认永久删除备份快照 ' + id + '？删除后不可恢复。',
      confirmLabel: '确认删除',
      danger: true,
    });
    if (!ok) return;
    task.run(async()=>{
      if(selected===id){select('');confirmDatabase('');}
      await request(apiPath+'/delete',{id});
      await refreshNow();
      notify('已删除历史备份快照。');
    });
  }
  return <Panel title="数据库备份与还原" hint="备份 MySQL 业务库的表结构和数据，文件保存在服务器私有卷。">
    <Message value={task.message}/>
    {pollWarning && <Message value={{text:pollWarning,tone:'warn'}} onClose={()=>setPollWarning('')}/>}
    <Load state={liveData ? {...state,data:liveData,error:null,loading:false} : state}>{data=>{
      if(!data.available)return <p>请在 1Panel 为 API 挂载 ops_backups 卷，并设置 JOKER_OPS_BACKUP_DIR 后启用。</p>;
      const {database:name,backups,job,pending,recoveryRequired}=data.state;
      const disk=data.disk;
      const lastError=data.lastError;
      return <>
        <p>
          <strong>{name}</strong> · {backups.length} 份备份
          {disk && disk.totalBytes > 0 && ` · 备份卷可用 ${formatGiB(disk.usableBytes)} / 共 ${formatGiB(disk.totalBytes)}`}
        </p>
        <div className="toolbar">
          <form onSubmit={e=>{e.preventDefault();backup();}}><Primary disabled={task.busy||data.creating||recoveryRequired}>{data.creating?'正在备份':'创建备份'}</Primary></form>
          <Action onClick={refreshNow}>刷新记录</Action>
        </div>
        {lastError?.message && <Message value={{error:true,text:`最近一次异步备份异常：${lastError.message}${lastError.time && Number.isFinite(new Date(lastError.time).getTime()) ? ' · '+new Date(lastError.time).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false }) : ''}`}}/>}
        {job?.message&&<p role="status">{job.message}{job.time && Number.isFinite(new Date(job.time).getTime()) ? ' · '+new Date(job.time).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false }) : ''}</p>}
        <Table rows={backups.map(b=>{const dt=new Date(b.created);return {...b,created:Number.isFinite(dt.getTime())?dt.toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false }):(b.created||'—'),size:(b.bytes/1048576).toFixed(2)+' MiB'};})}
          columns={['id','created','kind','operator','size']} labels={{id:'备份编号',created:'备份时间',kind:'来源',size:'压缩大小'}}
          empty="尚未创建业务库备份。"
          action={b=><div className="op-inline">
            <Action disabled={task.busy||data.creating} onClick={()=>verifyBackup(b.id)}>校验完整性</Action>
            <Action disabled={task.busy||!!pending||data.creating||recoveryRequired} onClick={()=>{select(b.id);confirmDatabase('');}}>还原备份</Action>
            <Action danger disabled={task.busy||pending===b.id||data.creating||recoveryRequired} onClick={()=>removeBackup(b.id)}>删除</Action>
          </div>}/>
        {selected&&<form className="op-form" onSubmit={queue}>
          <h3 className="op-subhead">登记还原单</h3>
          <p className="op-note">将使用备份 {selected} 覆盖业务库。提交只登记任务，执行时会自动保留操作前的备份。</p>
          <Field label={'输入库名 '+name+' 确认'}><input value={database} onChange={e=>confirmDatabase(e.target.value)} required autoComplete="off"/></Field>
          <div className="op-actions">
            <Primary disabled={task.busy||database!==name}>确认登记</Primary>
            <Action onClick={()=>select('')}>取消</Action>
          </div>
        </form>}
        {(pending||recoveryRequired)&&<div className="op-stack">
          <h3>{recoveryRequired?'维护中断恢复':'执行已登记的还原'}</h3>
          <p>在 1Panel 进入当前编排的宿主机目录，核对编排名。停止写入，保留当前 Redis、MongoDB 和配置卷，并准备与目标 MySQL 备份同一停写窗口的配套快照。</p>
          {(() => {
            const actionArg = recoveryRequired ? '--recover' : '--execute-pending';
            const pureJavaCmd = 'docker compose --profile gold stop gold rooms data api\n' + restore + ' ' + actionArg;
            const nativeCmd = 'docker compose --profile gold stop gold hall-4700 douniu alloc user data api\n' + restore + ' ' + actionArg;
            return (
              <div className="op-stack">
                <div>
                  <p className="op-note">纯 Java 编排（pure-java.yml）：</p>
                  <div className="op-code-block">
                    <pre>{pureJavaCmd}</pre>
                    <CopyButton text={pureJavaCmd} label="复制纯 Java 停写还原命令" />
                  </div>
                </div>
                <div>
                  <p className="op-note">混合 / 原生编排（docker-compose.yml）：</p>
                  <div className="op-code-block">
                    <pre>{nativeCmd}</pre>
                    <CopyButton text={nativeCmd} label="复制混合编排停写还原命令" />
                  </div>
                </div>
              </div>
            );
          })()}
          <p>命令成功后用 1Panel 恢复配套快照，核对玩家余额与房间局号，再用原编排启动服务。中断时使用同一命令加 --recover 恢复操作前的数据库。</p>
          {!recoveryRequired&&<Action danger disabled={task.busy} onClick={()=>cancel(pending)}>取消待执行还原</Action>}
        </div>}
      </>;
    }}</Load>
  </Panel>;
}
