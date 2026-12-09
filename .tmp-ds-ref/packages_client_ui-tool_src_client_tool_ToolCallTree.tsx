/** Root/subcall Tool composition with one ke
yed atomic dispatch path. */
import { memo, u
seCallback, useMemo, type ReactNode } from 'r
eact'
import type { ToolCallBlock } from '@de
epseek-ai/dsh-client-ui-chat/client'
import t
ype { ToolCallOwnerProps, ToolCallPhaseProps,
 ToolTreeProps } from '../contract/slots.ts'

import { toolRowModel } from './models/tool-c
all-model.ts'
import { GenericToolCard } from
 './toolviews/GenericToolCard.tsx'
import css
 from './ToolCallTree.module.css'

function t
oolCallPhase(block: ToolCallBlock): ToolCallP
haseProps {
  if ('kind' in block) return { p
hase: 'result', block }
  return block.phase 
=== 'preparing' ? { phase: 'preparing', block
 } : { phase: 'start', block }
}

/** Resolve
 a Tool call's wire name from its current sta
ge. */
function callName(call: ToolCallPhaseP
rops): string {
  return call.phase === 'resu
lt' ? call.block.call?.name ?? '' : call.bloc
k.name
}

/** One atomic call dispatched thro
ugh the Tool-owned keyed slot. */
const ToolC
all = memo(function ToolCall({
  renderSlot, 
callId, toolName, call, openFile, renderFallb
ack, cwd, home, inspectCall, loadImage, useDi
sclosure, children,
}: Pick<ToolTreeProps, 'r
enderSlot' | 'openFile' | 'cwd' | 'inspectCal
l' | 'loadImage' | 'useDisclosure'> & {
  ren
derFallback: (owner: ToolCallOwnerProps) => R
eactNode
  callId: string
  toolName: string

  call: ToolCallPhaseProps
  home?: string | 
undefined
  children?: ReactNode
}) {
  const
 owner: ToolCallOwnerProps = useMemo(() => ({

    callId,
    toolName,
    ...call,
    o
penFile,
    cwd,
    home,
    loadImage,
  
  useDisclosure,
    inspect: inspectCall ===
 undefined ? undefined : () => { inspectCall(
callId) },
  }), [callId, toolName, call, ope
nFile, cwd, home, loadImage, inspectCall, use
Disclosure])
  const autoReviewDenied = useMe
mo(
    () => call.phase === 'result' && tool
RowModel(toolName, call.block).autoReviewDeni
al !== null,
    [toolName, call],
  )
  retu
rn (
    <div
      className={css.callRow}
 
     data-chat-anchor-key={`call:${callId}`}

      data-chat-call-id={callId}
    >
      
{autoReviewDenied
        ? renderFallback(ow
ner)
        : renderSlot('tool.call.toolview
', owner, {
          entryKey: toolName,
   
       fallback: renderFallback(owner),
     
   })}
      {children}
    </div>
  )
})

co
nst ToolCallBranch = memo(function ToolCallBr
anch({
  renderSlot, block, cwd, home, openFi
le, renderFallback, inspectCall, loadImage, u
seDisclosure,
}: Pick<ToolTreeProps, 'renderS
lot' | 'cwd' | 'openFile' | 'inspectCall' | '
loadImage' | 'useDisclosure'> & {
  renderFal
lback: (owner: ToolCallOwnerProps) => ReactNo
de
  block: ToolCallBlock
  home?: string | u
ndefined
}) {
  const call = useMemo(() => to
olCallPhase(block), [block])
  return (
    <
ToolCall
      renderSlot={renderSlot}
      
callId={call.block.callId}
      toolName={ca
llName(call)}
      call={call}
      openFil
e={openFile}
      renderFallback={renderFall
back}
      cwd={cwd}
      home={home}
     
 inspectCall={inspectCall}
      useDisclosur
e={useDisclosure}
      loadImage={loadImage}

    >
      {call.phase !== 'preparing' && c
all.block.subCalls.length > 0 ? (
        <di
v className={css.subCalls} data-subcalls>
   
       {call.block.subCalls.map(child => (
  
          <ToolCallBranch
              key={
child.callId}
              renderSlot={rende
rSlot}
              block={child}
          
    cwd={cwd}
              home={home}
     
         openFile={openFile}
              re
nderFallback={renderFallback}
              i
nspectCall={inspectCall}
              useDis
closure={useDisclosure}
              loadIma
ge={loadImage}
            />
          ))}
 
       </div>
      ) : null}
    </ToolCall>

  )
})

/**
 * Render one root Tool call and
 its recursive children through the same
 * a
tomic keyed dispatch.
 * @param props - whole
-Tool owner data and the Tool-owned child-slo
t share.
 * @returns the Tool call tree.
 */

export function ToolCallTree({
  renderSlot, 
node, cwd, openFile, inspectCall, loadImage, 
useDisclosure, useHostInfo, t, useContextMenu
, sessionId, resolveFilePath,
}: ToolTreeProp
s) {
  const { getTriggerProps } = useContext
Menu()
  const getFileTriggerProps = useCallb
ack((path: string) => getTriggerProps(() => (
{
    kind: 'file', value: { sessionId, path:
 resolveFilePath(path) },
  })), [getTriggerP
rops, sessionId, resolveFilePath])
  const re
nderFallback = useCallback((owner: ToolCallOw
nerProps) =>
    <GenericToolCard {...owner} 
t={t} getFileTriggerProps={getFileTriggerProp
s} />, [t, getFileTriggerProps])
  const home
 = useHostInfo(info => info.home)
  return (

    <ToolCallBranch
      renderSlot={renderS
lot}
      block={node.data.root}
      cwd={
cwd}
      home={home}
      openFile={openFi
le}
      renderFallback={renderFallback}
   
   inspectCall={inspectCall}
      useDisclos
ure={useDisclosure}
      loadImage={loadImag
e}
    />
  )
}


