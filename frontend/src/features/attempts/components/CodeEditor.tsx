// CodeEditor is the SOLE permitted import site for @monaco-editor/react.
// See .eslintrc.cjs `no-restricted-imports` rule.
import Editor, { type OnMount } from '@monaco-editor/react';
import { useRef } from 'react';
import type { Language } from '@/types/domain';

interface Props {
  value: string;
  onChange: (next: string) => void;
  language: Language;
  onSubmit?: () => void;
  readOnly?: boolean;
  height?: string | number;
  ariaLabel?: string;
}

const MONACO_LANG: Record<Language, string> = {
  python: 'python',
  java: 'java',
  javascript: 'javascript',
};

export function CodeEditor({
  value,
  onChange,
  language,
  onSubmit,
  readOnly,
  height = 480,
  ariaLabel,
}: Props) {
  const onSubmitRef = useRef(onSubmit);
  onSubmitRef.current = onSubmit;

  const handleMount: OnMount = (editor, monaco) => {
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, () => {
      onSubmitRef.current?.();
    });
    if (ariaLabel) {
      editor.updateOptions({ ariaLabel });
    }
  };

  return (
    <div className="overflow-hidden rounded-md border">
      <Editor
        height={height}
        language={MONACO_LANG[language]}
        value={value}
        onChange={(v) => onChange(v ?? '')}
        onMount={handleMount}
        theme="vs-dark"
        options={{
          readOnly,
          minimap: { enabled: false },
          fontSize: 14,
          fontFamily: 'JetBrains Mono, D2Coding, monospace',
          tabSize: 4,
          insertSpaces: true,
          scrollBeyondLastLine: false,
          automaticLayout: true,
        }}
      />
    </div>
  );
}
