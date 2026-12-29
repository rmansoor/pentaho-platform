/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { InputHTMLAttributes, Ref, SelectHTMLAttributes, TextareaHTMLAttributes } from 'react';
import { cn } from '../lib/cn';

/*
 * Form fields with the console's look: the same classes the screens used on native fields, so moving a screen over
 * changes nothing on screen. Each is the native element (labels, forms and tests work as before); `invalid` sets
 * aria-invalid and a danger border.
 */

export type FieldSize = 'md' | 'sm' | 'xs';

const box = 'rounded-control border bg-surface text-fg disabled:cursor-not-allowed disabled:opacity-60';
const border = (invalid: boolean | undefined) => (invalid ? 'border-danger-fg' : 'border-border-strong');
const heights: Record<FieldSize, string> = { md: 'h-10 px-3', sm: 'h-9 px-2', xs: 'h-8 px-2' };

interface FieldExtras {
  /** md 40 px (forms), sm 36 px (toolbars, filters), xs 32 px (inside tables). */
  size?: FieldSize;
  invalid?: boolean;
  /** For code, ids and paths. */
  mono?: boolean;
}

export interface InputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'size'>, FieldExtras {
  ref?: Ref<HTMLInputElement>;
}

export function Input({ size = 'md', invalid, mono, className, ...rest }: InputProps) {
  return (
    <input
      aria-invalid={invalid || undefined}
      className={cn(box, border(invalid), heights[size], mono && 'font-mono text-[13px]', 'placeholder:text-fg-muted', className)}
      {...rest}
    />
  );
}

export interface TextareaProps extends TextareaHTMLAttributes<HTMLTextAreaElement>, Omit<FieldExtras, 'size'> {
  ref?: Ref<HTMLTextAreaElement>;
}

export function Textarea({ invalid, mono, className, ...rest }: TextareaProps) {
  return (
    <textarea
      aria-invalid={invalid || undefined}
      className={cn(box, border(invalid), 'px-3 py-2', mono && 'font-mono text-[12px]', 'placeholder:text-fg-muted', className)}
      {...rest}
    />
  );
}

export interface SelectProps extends Omit<SelectHTMLAttributes<HTMLSelectElement>, 'size'>, FieldExtras {
  ref?: Ref<HTMLSelectElement>;
}

/** A native <select>: the browser's own list is the most accessible one, on every device. */
export function Select({ size = 'sm', invalid, mono, className, children, ...rest }: SelectProps) {
  return (
    <select aria-invalid={invalid || undefined} className={cn(box, border(invalid), heights[size], mono && 'font-mono text-[13px]', className)} {...rest}>
      {children}
    </select>
  );
}
