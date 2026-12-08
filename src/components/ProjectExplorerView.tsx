import React, { useMemo, useState } from 'react';
import { Check, Copy, FileCode2, Search } from 'lucide-react';
import { ANDROID_PROJECT_FILES, type ProjectFileEntry } from '../data/androidProjectFiles';

const CATEGORIES: Array<'All' | ProjectFileEntry['category']> = [
  'All',
  'Docs',
  'Gradle & Manifest',
  'Security & Storage',
  'Capture & WebRTC',
  'Session & Service',
  'Compose UI',
  'Tests',
];

export const ProjectExplorerView: React.FC = () => {
  const [selectedCategory, setSelectedCategory] = useState<'All' | ProjectFileEntry['category']>('All');
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedPath, setSelectedPath] = useState<string>(ANDROID_PROJECT_FILES[0].path);
  const [copied, setCopied] = useState(false);

  const filteredFiles = useMemo(() => {
    return ANDROID_PROJECT_FILES.filter((file) => {
      const catOk = selectedCategory === 'All' || file.category === selectedCategory;
      const q = searchQuery.trim().toLowerCase();
      const searchOk =
        !q ||
        file.path.toLowerCase().includes(q) ||
        file.category.toLowerCase().includes(q);
      return catOk && searchOk;
    });
  }, [selectedCategory, searchQuery]);

  const activeFile = useMemo(() => {
    return (
      ANDROID_PROJECT_FILES.find((f) => f.path === selectedPath) ??
      filteredFiles[0] ??
      ANDROID_PROJECT_FILES[0]
    );
  }, [selectedPath, filteredFiles]);

  const handleCopy = async () => {
    await navigator.clipboard.writeText(activeFile.content);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-slate-900 dark:text-slate-100">
            Android Studio Project Files
          </h1>
          <p className="text-sm text-slate-600 dark:text-slate-400">
            {ANDROID_PROJECT_FILES.length} source, Gradle, resource, test, and documentation files in the workspace root.
          </p>
        </div>

        <div className="relative w-full sm:w-72">
          <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
          <input
            type="search"
            aria-label="Filter project files"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Filter by file path..."
            className="w-full pl-9 pr-3 py-2 min-h-[42px] rounded-xl border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 text-slate-900 dark:text-slate-100 placeholder:text-slate-400 dark:placeholder:text-slate-500 text-sm"
          />
        </div>
      </div>

      {/* Category Filter Tabs */}
      <div className="flex flex-wrap gap-1.5">
        {CATEGORIES.map((cat) => (
          <button
            key={cat}
            type="button"
            onClick={() => setSelectedCategory(cat)}
            className={`px-3 py-2 min-h-[40px] rounded-lg text-xs font-medium whitespace-nowrap shrink-0 ${
              selectedCategory === cat
                ? 'bg-sky-800 text-white'
                : 'bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 text-slate-800 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800'
            }`}
          >
            {cat}
          </button>
        ))}
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-[320px_1fr] gap-5 items-start">
        {/* File List */}
        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 overflow-hidden max-h-[640px] overflow-y-auto">
          {filteredFiles.length === 0 ? (
            <div className="p-5 text-xs text-slate-500 dark:text-slate-400">No files match "{searchQuery}".</div>
          ) : (
            filteredFiles.map((file) => {
              const isSelected = file.path === activeFile.path;
              return (
                <button
                  key={file.path}
                  type="button"
                  onClick={() => setSelectedPath(file.path)}
                  className={`w-full text-left px-4 py-3 border-b border-slate-100 dark:border-slate-800 last:border-b-0 flex items-start gap-2.5 ${
                    isSelected
                      ? 'bg-sky-50 dark:bg-sky-900/50 text-sky-950 dark:text-sky-100'
                      : 'hover:bg-slate-50 dark:hover:bg-slate-800 text-slate-800 dark:text-slate-200'
                  }`}
                >
                  <FileCode2 className="w-4 h-4 shrink-0 mt-0.5 text-slate-400 dark:text-slate-500" />
                  <div className="min-w-0">
                    <div className="text-xs font-mono font-medium truncate">{file.path}</div>
                    <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                      {file.category}
                    </div>
                  </div>
                </button>
              );
            })
          )}
        </div>

        {/* File Viewer */}
        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 overflow-hidden">
          <div className="px-4 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center justify-between gap-3">
            <div className="min-w-0">
              <div className="text-xs font-mono font-semibold truncate text-slate-900 dark:text-slate-100">
                {activeFile.path}
              </div>
              <div className="text-[11px] text-slate-500 dark:text-slate-400">
                {activeFile.category} · {activeFile.content.split('\n').length} lines
              </div>
            </div>
            <button
              type="button"
              onClick={handleCopy}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 text-slate-800 dark:text-slate-100 text-xs font-medium flex items-center gap-1.5 whitespace-nowrap shrink-0 hover:bg-slate-50 dark:hover:bg-slate-700"
            >
              {copied ? <Check className="w-3.5 h-3.5 text-emerald-600 dark:text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
              <span>{copied ? 'Copied' : 'Copy File'}</span>
            </button>
          </div>
          <pre className="p-4 text-xs font-mono leading-relaxed overflow-x-auto max-h-[580px] overflow-y-auto bg-slate-950 text-slate-100">
            <code>{activeFile.content}</code>
          </pre>
        </div>
      </div>
    </div>
  );
};
