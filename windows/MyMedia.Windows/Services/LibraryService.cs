using MyMedia.Windows.Models;

namespace MyMedia.Windows.Services;

public sealed class LibraryService
{
    private static readonly HashSet<string> PhotoExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".jpg", ".jpeg", ".png", ".bmp", ".webp", ".tif", ".tiff", ".heic", ".avif" };
    private static readonly HashSet<string> VideoExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".mp4", ".m4v", ".mov", ".avi", ".mkv", ".wmv", ".webm", ".3gp" };

    public async Task<IReadOnlyList<MediaFile>> ScanAsync(IEnumerable<string> roots, CancellationToken cancellationToken = default)
    {
        return await Task.Run(() =>
        {
            var found = new Dictionary<string, MediaFile>(StringComparer.OrdinalIgnoreCase);
            foreach (var root in roots.Where(Directory.Exists))
            {
                cancellationToken.ThrowIfCancellationRequested();
                var pending = new Stack<string>();
                pending.Push(root);
                while (pending.Count > 0)
                {
                    cancellationToken.ThrowIfCancellationRequested();
                    var folder = pending.Pop();
                    try
                    {
                        foreach (var subfolder in Directory.EnumerateDirectories(folder))
                        {
                            try { pending.Push(subfolder); } catch { /* inaccessible folder */ }
                        }
                        foreach (var path in Directory.EnumerateFiles(folder))
                        {
                            try
                            {
                                var ext = Path.GetExtension(path);
                                var kind = ext.Equals(".gif", StringComparison.OrdinalIgnoreCase) ? MediaKind.Gif
                                    : VideoExtensions.Contains(ext) ? MediaKind.Video
                                    : PhotoExtensions.Contains(ext) ? MediaKind.Photo : (MediaKind?)null;
                                if (kind is null) continue;
                                var info = new FileInfo(path);
                                found[path] = new MediaFile
                                {
                                    FullPath = path,
                                    Name = info.Name,
                                    Extension = ext,
                                    Kind = kind.Value,
                                    Size = info.Length,
                                    Modified = info.LastWriteTime
                                };
                            }
                            catch { /* file may be locked or removed while scanning */ }
                        }
                    }
                    catch { /* access denied or disconnected drive */ }
                }
            }
            return (IReadOnlyList<MediaFile>)found.Values.OrderByDescending(x => x.Modified).ToArray();
        }, cancellationToken);
    }
}