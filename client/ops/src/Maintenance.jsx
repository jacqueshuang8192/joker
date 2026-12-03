import React, {useEffect,useState} from 'react';
import {request} from './api';
import {Action, Field, Load, Message, Panel, Primary, Table, useLoad, useTask} from './ui';

const restore='docker compose run --rm --no-deps --entrypoint java api -Dloader.main=com.j.joker.operations.MaintenanceRestore -cp /srv/joker/joker-api.jar org.springframework.boot.loader.launch.PropertiesLauncher';
const apiPath='workbench/maintenance';
export default function Maintenance(){
  const state=useLoad(apiPath);
  const task=useTask();
  const [selected,select]=useState(''),[database,confirmDatabase]=useState('');
  const creating=state.data?.creating;
  useEffect(()=>{
    if(!creating)return;
    const timer=setTimeout(state.reload,2500);
    return ()=>clearTimeout(timer);
  },[creating,state.data]);
  function backup(){task.run(async()=>{await request(apiPath+'/backup',{});state.reload();return '已提交备份任务。';});}
  function queue(event){
    event.preventDefault();
    task.run(async()=>{
      await request(apiPath+'/restore',{id:selected,database});
      select('');confirmDatabase('');state.reload();return '还原单已登记，请在停写窗口执行。';
    });
  }
  function cancel(id){task.run(async()=>{await request(apiPath+'/cancel',{id});state.reload();return '还原单已取消。';});}
  return <Panel title="数据库备份与还原" hint="备份 MySQL 业务库的表结构和数据，文件保存在服务器私有卷。">
    <Message value={task.message}/>
    <Load state={state}>{data=>{
      if(!data.available)return <p>请在 1Panel 为 API 挂载 ops_backups 卷，并设置 JOKER_OPS_BACKUP_DIR 后启用。</p>;
      const {database:name,backups,job,pending,recoveryRequired}=data.state;
      return <>
        <p><strong>{name}</strong> · {backups.length} 份备份</p>
        <div className="toolbar">
          <form onSubmit={e=>{e.preventDefault();backup();}}><Primary disabled={task.busy||data.creating||recoveryRequired}>{data.creating?'正在备份':'创建备份'}</Primary></form>
          <Action onClick={state.reload}>刷新记录</Action>
        </div>
        {job.message&&<p role="status">{job.message} · {new Date(job.time).toLocaleString('zh-CN')}</p>}
        <Table rows={backups.map(b=>({...b,created:new Date(b.created).toLocaleString('zh-CN'),size:(b.bytes/1048576).toFixed(2)+' MiB'}))}
          columns={['id','created','kind','operator','size']} labels={{id:'备份编号',created:'备份时间',kind:'来源',size:'压缩大小'}}
          empty="尚未创建业务库备份。"
          action={b=><Action disabled={task.busy||!!pending||data.creating||recoveryRequired} onClick={()=>{select(b.id);confirmDatabase('');}}>还原备份</Action>}/>
        {selected&&<form className="op-form" onSubmit={queue}>
          <h3 className="op-subhead">登记还原单</h3>
          <p className="op-note">将使用备份 {selected} 覆盖业务库。提交只登记任务，执行时会自动保留操作前的备份。</p>
          <Field label={'输入库名 '+name+' 确认'}><input value={database} onChange={e=>confirmDatabase(e.target.value)} required autoComplete="off"/></Field>
          <div className="op-actions">
            <Primary disabled={task.busy||database!==name}>确认登记</Primary>
            <Action onClick={()=>select('')}>取消</Action>
          </div>
        </form>}
        {(pending||recoveryRequired)&&<div>
          <h3>{recoveryRequired?'维护中断恢复':'执行已登记的还原'}</h3>
          <p>在 1Panel 进入当前编排的宿主机目录，核对编排名。停止写入，保留当前 Redis、MongoDB 和配置卷，并准备与目标 MySQL 备份同一停写窗口的配套快照。</p>
          <pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}}>{'docker compose --profile gold stop gold rooms data api\n'+restore+' '+(recoveryRequired?'--recover':'--execute-pending')}</pre>
          <p>命令成功后用 1Panel 恢复配套快照，核对玩家余额与房间局号，再用原编排启动服务。中断时使用同一命令加 --recover 恢复操作前的数据库。</p>
          {!recoveryRequired&&<Action disabled={task.busy} onClick={()=>cancel(pending)}>取消待执行还原</Action>}
        </div>}
      </>;
    }}</Load>
  </Panel>;
}
