namespace MyMedia.Windows.Models;

public enum MediaKind { Photo, Video, Gif }

public sealed class MediaFile
{
    public required string FullPath { get; init; }
    public required string Name { get; init; }
    public required string Extension { get; init; }
    public required MediaKind Kind { get; init; }
    public long Size { get; init; }
    public DateTime Modified { get; init; }
    public string Folder => Path.GetDirectoryName(FullPath) ?? "";
}