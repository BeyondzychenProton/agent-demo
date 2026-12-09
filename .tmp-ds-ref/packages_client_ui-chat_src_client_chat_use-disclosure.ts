/** Bind independent disclosure state to a Ch
at seat's reset source. */
import { useCallba
ck, useState, useSyncExternalStore } from 're
act'
import type { ObservableSnapshot } from 
'@deepseek-ai/dsh-client-store'
import type {
 UseDisclosure } from '../contract/slots.ts'


/**
 * Own one initially collapsed disclosur
e without an external subscription.
 * @param
 version - reset generation; unchanged genera
tions retain local open state.
 * @returns th
e open state, an explicit setter, and a toggl
e action.
 */
export function useDisclosure(v
ersion = 0): ReturnType<UseDisclosure> {
  co
nst [expandedVersion, setExpandedVersion] = u
seState<number | null>(null)
  const expanded
 = expandedVersion === version
  const setExp
anded = useCallback((open: boolean) => {
    
setExpandedVersion(open ? version : null)
  }
, [version])
  const toggle = useCallback(() 
=> {
    setExpandedVersion(previous => previ
ous === version ? null : version)
  }, [versi
on])
  return { expanded, setExpanded, toggle
 }
}

/**
 * Bind a Hook without subscribing 
until a component calls it.
 * @param reset -
 stable source whose version advances when th
e seat is hidden by its Turn.
 * @returns a H
ook with independent open state for each invo
cation.
 */
export function bindDisclosure(re
set: ObservableSnapshot<number>): UseDisclosu
re {
  const subscribe = (listener: () => voi
d) => reset.subscribe(listener)
  const getSn
apshot = () => reset.getSnapshot()
  return f
unction useBoundDisclosure() {
    const vers
ion = useSyncExternalStore(subscribe, getSnap
shot)
    return useDisclosure(version)
  }
}



