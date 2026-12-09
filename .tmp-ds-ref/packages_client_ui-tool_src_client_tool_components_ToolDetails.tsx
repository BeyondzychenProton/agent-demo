/** Compact, read-only fields and lists for r
ecorded Tool results. */
import { useState } 
from 'react'
import {
  CodeBlock, MarkdownTe
xt, IconCheckOutlineRegular, IconChevronRight
OutlineRegular, IconPlayOutlineRegular,
} fro
m '@deepseek-ai/dsh-client-ui-primitives'
imp
ort type { TranslateNS } from '@deepseek-ai/d
sh-client-ui-slots'
import type { OpenFileOpt
ions } from '@deepseek-ai/dsh-client-ui-chat/
client'
import { codeToolbarLabels, markdownL
abels } from '../models/primitive-labels.ts'

import css from './ToolDetails.module.css'

/
** One recorded entity, receipt, or collapsib
le group of related values. */
export interfa
ce ToolDetailItem {
  title?: string
  subtit
le?: string
  description?: string
  badge?: 
{ label: string; tone: 'neutral' | 'info' | '
success' | 'warning' | 'error' }
  status?: {
 value: 'completed' | 'in_progress' | 'pendin
g'; label: string }
  previousStatus?: string

  change?: { value: 'added' | 'removed' | 'u
pdated'; label: string }
  fields: readonly {
 label: string; value: string }[]
  lines?: r
eadonly string[]
  markdown?: string
  code?:
 { text: string; language?: string }
  locati
on?: { path: string; line?: number }
  groups
?: readonly { label: string; items: readonly 
ToolDetailItem[] }[]
}

/** Localized display
 data shared by the built-in detail cards. */

export interface ToolDetailsModel {
  items:
 readonly ToolDetailItem[]
  /** Tight rows w
ith single-line subtitles that can expand in 
place. */
  compact?: boolean
  summary?: str
ing
  /** Header text while expanded, omittin
g a receipt status shown in the body. */
  ex
pandedSummary?: string
  empty?: string
  cap
tion?: string
  unchanged?: { label: string; 
items: ToolDetailsModel['items'] }
}

interfa
ce DetailContentProps {
  t: TranslateNS<'con
versation'>
  onOpenFile?: ((path: string, op
tions?: OpenFileOptions) => void) | undefined

}

function DetailItem({ item, compact, t, o
nOpenFile }: { item: ToolDetailItem; compact?
: boolean | undefined } & DetailContentProps)
 {
  const status = item.status
  const [expa
nded, setExpanded] = useState(false)
  return
 (
    <li className={css.item} data-change={
item.change?.value}>
      {item.title !== un
defined && (
        <div className={css.head
ing}>
          {status !== undefined && (
  
          <span className={css.status} role="
img" aria-label={item.change?.label ?? status
.label}>
              {item.change?.value ==
= 'added' ? '+'
                : item.change
?.value === 'removed' ? '−'
               
   : status.value === 'completed' ? <IconChec
kOutlineRegular size={14} />
                
    : status.value === 'in_progress' ? <IconP
layOutlineRegular size={14} />
              
        : <span className={css.pending} />}
 
           </span>
          )}
          {it
em.location !== undefined && onOpenFile !== u
ndefined ? (
            <button className={c
ss.path} type="button" onClick={() => {
     
         const location = item.location
     
         if (location !== undefined) onOpenFi
le(location.path, location.line === undefined
 ? undefined : { line: location.line })
     
       }}>{item.title}</button>
          ) :
 <span className={css.text}>{item.title}</spa
n>}
          {item.badge !== undefined && <s
pan className={css.badge} data-tone={item.bad
ge.tone}>{item.badge.label}</span>}
         
 {status !== undefined && (
            <span
 className={css.statusText}>
              {i
tem.previousStatus !== undefined && (
       
         <><span className={css.previous}>{it
em.previousStatus}</span><span> → </span></
>
              )}
              <span>{statu
s.label}</span>
              {item.change?.v
alue === 'updated' && item.previousStatus ===
 undefined && <span> · {item.change.label}</
span>}
            </span>
          )}
     
   </div>
      )}
      {item.subtitle !== u
ndefined && (compact ? (
        <button
    
      type="button"
          className={css.
subtitleToggle}
          aria-expanded={expa
nded}
          aria-label={item.title === un
defined
            ? t(expanded ? 'collapse'
 : 'expand')
            : t(expanded ? 'subt
itle.collapse' : 'subtitle.expand', { name: i
tem.title })}
          onClick={() => { setE
xpanded(value => !value) }}
        >
       
   <span>{item.subtitle}</span><IconChevronRi
ghtOutlineRegular size={12} />
        </butt
on>
      ) : <div className={css.subtitle}>{
item.subtitle}</div>)}
      {item.descriptio
n !== undefined && <p className={css.descript
ion}>{item.description}</p>}
      {item.fiel
ds.length > 0 && (
        <dl className={css
.fields}>
          {item.fields.map(field =>
 (
            <div key={field.label} classNa
me={css.field}>
              <dt>{field.labe
l}</dt>
              <dd>{field.value}</dd>

            </div>
          ))}
        </dl
>
      )}
      {item.lines !== undefined &&
 <ul className={css.lines}>{item.lines.map((l
ine, index) => <li key={index}>{line}</li>)}<
/ul>}
      {item.markdown !== undefined && <
div className={css.prose}><MarkdownText text=
{item.markdown} labels={markdownLabels(t)} />
</div>}
      {item.code !== undefined && (
 
       <CodeBlock
          toolbarLabels={co
deToolbarLabels(t)}
          className={css.
code} code={item.code.text} lang={item.code.l
anguage}
          copyLabel={t('copy')} copi
edLabel={t('copied')}
        />
      )}
   
   {item.groups?.map((group, index) => (
    
    <details key={index} className={css.group
}>
          <summary><IconChevronRightOutlin
eRegular /><span>{group.label}</span></summar
y>
          <ul className={css.list}>
      
      {group.items.map((child, childIndex) =>
 <DetailItem key={childIndex} item={child} t=
{t} onOpenFile={onOpenFile} />)}
          </
ul>
        </details>
      ))}
    </li>
  
)
}

/**
 * Render recorded values with local
 disclosures, copy controls, and file navigat
ion.
 * @param props.model - Localized fields
 or list items; an empty list uses its empty 
label.
 * @param props.hasInspect - Reserve s
pace for the row's upper-right Inspect button
.
 * @param props.t - Conversation dictionary
 for shared Markdown and code controls.
 * @p
aram props.onOpenFile - Open a recorded file 
location in the session workspace.
 * @return
s The expanded detail body.
 */
export functi
on ToolDetails({ model, hasInspect = false, t
, onOpenFile }: {
  model: ToolDetailsModel
 
 hasInspect?: boolean
} & DetailContentProps)
 {
  return (
    <div
      className={css.r
oot}
      data-compact={model.compact || und
efined}
      data-inspect={hasInspect || und
efined}
      data-caption={model.caption !==
 undefined || undefined}
    >
      {model.c
aption !== undefined && <div className={css.c
aption}>{model.caption}</div>}
      {model.i
tems.length === 0 ? <p className={css.empty}>
{model.empty}</p> : (
        <ul className={
css.list}>
          {model.items.map((item, 
index) => <DetailItem key={index} item={item}
 compact={model.compact} t={t} onOpenFile={on
OpenFile} />)}
        </ul>
      )}
      {
model.unchanged !== undefined && (
        <d
etails className={css.unchanged}>
          <
summary><IconChevronRightOutlineRegular />{mo
del.unchanged.label}</summary>
          <ul 
className={css.list}>
            {model.unch
anged.items.map((item, index) => <DetailItem 
key={index} item={item} t={t} onOpenFile={onO
penFile} />)}
          </ul>
        </detai
ls>
      )}
    </div>
  )
}


