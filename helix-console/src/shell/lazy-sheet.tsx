import { lazy, Suspense, useState, type ComponentType } from 'react';

/**
 * A sheet or dialog that is downloaded the first time it opens (its `target` isn't null), so it stays
 * out of the console's first download. Once loaded it stays mounted, so closing it animates as usual.
 */
export function lazySheet<P extends { target: unknown }>(load: () => Promise<ComponentType<P>>): ComponentType<P> {
  const Sheet = lazy(() => load().then((component) => ({ default: component as ComponentType<any> })));
  return function LazySheet(props: P) {
    const [opened, setOpened] = useState(false);
    if (props.target !== null && !opened) setOpened(true);
    if (!opened) return null;
    return (
      <Suspense fallback={null}>
        <Sheet {...props} />
      </Suspense>
    );
  };
}
